package com.icar03.localvoice.xiaozhi

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.random.Random

data class XiaozhiIdentity(
    val deviceId: String,
    val clientId: String,
    val otaUrl: String,
)

data class XiaozhiActivationInfo(
    val code: String,
    val message: String,
    val challenge: String,
)

data class XiaozhiOtaResult(
    val ok: Boolean,
    val wsUrl: String = "",
    val wsToken: String = "",
    val wsVersion: Int = 1,
    val activation: XiaozhiActivationInfo? = null,
    val error: String = "",
)

enum class ActivatePollState {
    ACTIVATED,
    PENDING,
    FAILED,
}

/**
 * Persists a stable Device-Id (MAC format) & Client-Id (UUID v4) and handles
 * Xiaozhi OTA bootstrap + xiaozhi.me 6-digit activation code flow.
 */
class XiaozhiOtaClient internal constructor(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE))

    companion object {
        private const val TAG = "XiaozhiOta"
        private const val PREFS = "xiaozhi_prefs"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_CLIENT_ID = "client_id"
        private const val KEY_OTA_URL = "ota_url"
        private const val KEY_WS_URL = "ws_url"
        private const val KEY_WS_TOKEN = "ws_token"
        private const val KEY_WS_VERSION = "ws_version"

        const val DEFAULT_OTA_URL = "https://api.tenclass.net/xiaozhi/ota/"
        private const val APP_VERSION = "2.5.4"
        private const val BOARD_NAME = "icar03-android"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .build()

    private fun newDeviceId(previous: String? = null): String {
        var next: String
        do {
            next = String.format(Locale.US, "02:ca:03:%02x:%02x:%02x",
                Random.nextInt(256), Random.nextInt(256), Random.nextInt(256))
        } while (next == previous)
        return next
    }

    @Synchronized
    fun resetBinding() {
        val previous = prefs.getString(KEY_DEVICE_ID, null)
        prefs.edit()
            .remove(KEY_WS_URL)
            .remove(KEY_WS_TOKEN)
            .remove(KEY_WS_VERSION)
            .putString(KEY_DEVICE_ID, newDeviceId(previous))
            .putString(KEY_CLIENT_ID, UUID.randomUUID().toString())
            .apply()
    }

    @Synchronized
    fun getIdentity(): XiaozhiIdentity {
        var deviceId = prefs.getString(KEY_DEVICE_ID, null)
        if (deviceId.isNullOrBlank()) {
            deviceId = newDeviceId()
            prefs.edit().putString(KEY_DEVICE_ID, deviceId).apply()
        }
        var clientId = prefs.getString(KEY_CLIENT_ID, null)
        if (clientId.isNullOrBlank()) {
            clientId = UUID.randomUUID().toString()
            prefs.edit().putString(KEY_CLIENT_ID, clientId).apply()
        }
        val otaUrl = prefs.getString(KEY_OTA_URL, DEFAULT_OTA_URL).orEmpty().ifBlank { DEFAULT_OTA_URL }
        return XiaozhiIdentity(deviceId = deviceId, clientId = clientId, otaUrl = otaUrl)
    }

    @Synchronized
    fun setOtaUrl(url: String) {
        val clean = url.trim().ifBlank { DEFAULT_OTA_URL }
        prefs.edit().putString(KEY_OTA_URL, clean).apply()
    }

    fun getCachedWsUrl(): String = prefs.getString(KEY_WS_URL, "").orEmpty()
    fun getCachedWsToken(): String = prefs.getString(KEY_WS_TOKEN, "").orEmpty()
    fun getCachedWsVersion(): Int = prefs.getInt(KEY_WS_VERSION, 1)

    @Synchronized
    internal fun cacheWebSocket(id: XiaozhiIdentity, url: String, token: String, version: Int) {
        // An in-flight bootstrap can finish after an unbind or OTA endpoint change.
        if (id != getIdentity() || url.isBlank()) return
        prefs.edit()
            .putString(KEY_WS_URL, url)
            .putString(KEY_WS_TOKEN, token)
            .putInt(KEY_WS_VERSION, version)
            .apply()
    }

    fun checkOta(id: XiaozhiIdentity = getIdentity()): XiaozhiOtaResult {
        val payload = JSONObject()
            .put("version", 2)
            .put("language", "zh-CN")
            .put("mac_address", id.deviceId)
            .put("uuid", id.clientId)
            .put("chip_model_name", "esp32s3")
            .put(
                "application",
                JSONObject()
                    .put("name", "xiaozhi")
                    .put("version", APP_VERSION)
            )
            .put(
                "board",
                JSONObject()
                    .put("type", BOARD_NAME)
                    .put("name", BOARD_NAME)
                    .put("mac", id.deviceId)
            )
            .put(
                "protocol",
                JSONObject().put(
                    "features",
                    JSONObject()
                        .put("mcp", true)
                        .put("mcp_20260728", true)
                        .put("aec", false)
                        .put("udp_probe", false)
                        .put("glyph_push", false)
                )
            )

        val req = Request.Builder()
            .url(id.otaUrl)
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .header("Device-Id", id.deviceId)
            .header("Client-Id", id.clientId)
            .header("User-Agent", "$BOARD_NAME/$APP_VERSION")
            .header("Accept-Language", "zh-CN")
            .header("Activation-Version", "1")
            .build()

        return runCatching {
            http.newCall(req).execute().use { resp ->
                val bodyStr = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return XiaozhiOtaResult(ok = false, error = "OTA HTTP ${resp.code}: ${bodyStr.take(120)}")
                }
                val root = JSONObject(bodyStr)
                val wsObj = root.optJSONObject("websocket")
                val wsUrl = wsObj?.optString("url", "").orEmpty()
                val wsToken = wsObj?.optString("token", "").orEmpty()
                val wsVersion = wsObj?.optInt("version", 1)?.takeIf { it in 1..3 } ?: 1

                cacheWebSocket(id, wsUrl, wsToken, wsVersion)

                val actObj = root.optJSONObject("activation")
                val activation = if (actObj != null && actObj.optString("code", "").isNotBlank()) {
                    XiaozhiActivationInfo(
                        code = actObj.optString("code", ""),
                        message = actObj.optString("message", ""),
                        challenge = actObj.optString("challenge", ""),
                    )
                } else {
                    null
                }

                Log.i(TAG, "OTA ok: wsUrl=$wsUrl needActivation=${activation != null}")
                XiaozhiOtaResult(
                    ok = true,
                    wsUrl = wsUrl,
                    wsToken = wsToken,
                    wsVersion = wsVersion,
                    activation = activation,
                )
            }
        }.getOrElse { e ->
            Log.e(TAG, "OTA request failed", e)
            XiaozhiOtaResult(ok = false, error = "OTA 网络异常: ${e.message}")
        }
    }

    fun pollActivateOnce(id: XiaozhiIdentity = getIdentity()): Pair<ActivatePollState, String> {
        val activateUrl = if (id.otaUrl.endsWith("/")) "${id.otaUrl}activate" else "${id.otaUrl}/activate"
        val req = Request.Builder()
            .url(activateUrl)
            .post("{}".toRequestBody(JSON_MEDIA))
            .header("Device-Id", id.deviceId)
            .header("Client-Id", id.clientId)
            .header("User-Agent", "$BOARD_NAME/$APP_VERSION")
            .header("Accept-Language", "zh-CN")
            .header("Activation-Version", "1")
            .build()

        return runCatching {
            http.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                when (resp.code) {
                    200 -> ActivatePollState.ACTIVATED to "设备激活成功"
                    202 -> ActivatePollState.PENDING to "等待在 xiaozhi.me 控制台输入验证码绑定..."
                    else -> ActivatePollState.FAILED to "激活查询失败 HTTP ${resp.code}: ${body.take(100)}"
                }
            }
        }.getOrElse { e ->
            ActivatePollState.FAILED to "激活查询网络异常: ${e.message}"
        }
    }
}
