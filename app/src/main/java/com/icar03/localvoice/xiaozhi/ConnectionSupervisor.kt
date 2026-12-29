package com.icar03.localvoice.xiaozhi

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.icar03.localvoice.AppPrefs
import java.util.concurrent.Executors

enum class ConnectionPhase {
    UNBOUND,
    ACTIVATING,
    READY,            // Bound & online, idle on-demand (no idle WebSocket -> never triggers server "goodbye")
    CONNECTING,
    ONLINE,           // Active voice session (LISTENING / SPEAKING / IDLE inside active session)
    OFFLINE_FALLBACK,
}

data class ConnectionSnapshot(
    val phase: ConnectionPhase,
    val sessionState: XiaozhiState = XiaozhiState.DISCONNECTED,
    val activationCode: String = "",
    val detail: String = "",
    val mcpReady: Boolean = false,
)

/**
 * On-demand connection supervisor matching official Xiaozhi firmware behavior:
 * - Once bound, stays in READY (zero idle WebSocket -> saves battery/4G and eliminates
 *   the server's 60s idle "我离开了" goodbye loop)
 * - Opening voice or text connects in ~200ms and executes seamlessly
 * - Monitors ConnectivityManager to switch smoothly between READY and OFFLINE_FALLBACK
 */
class ConnectionSupervisor(
    private val context: Context,
    private val prefs: AppPrefs,
    private val otaClient: XiaozhiOtaClient,
    private val client: XiaozhiClient,
    private val onLog: (String) -> Unit,
    private val onSnapshotChanged: (ConnectionSnapshot) -> Unit,
) {

    companion object {
        private const val TAG = "ConnSupervisor"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "xiaozhi-supervisor").apply { isDaemon = true }
    }

    @Volatile private var generation = 0L
    private var nextPoll: Runnable? = null
    private var networkCallbackRegistered = false

    @Volatile
    var mcpRegistered: Boolean = false
        private set

    @Volatile
    var snapshot: ConnectionSnapshot = ConnectionSnapshot(
        phase = if (prefs.xiaozhiBound) ConnectionPhase.READY else ConnectionPhase.UNBOUND,
        detail = if (prefs.xiaozhiBound) "已就绪（按需秒连）" else "尚未绑定小智",
    )
        private set

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            Log.i(TAG, "Network available")
            if (prefs.xiaozhiBound && !client.isConnected()) {
                refreshReadyState()
            }
        }

        override fun onLost(network: Network) {
            if (prefs.xiaozhiBound && !isNetworkAvailable()) {
                publish(
                    ConnectionSnapshot(
                        phase = ConnectionPhase.OFFLINE_FALLBACK,
                        detail = "网络断开，已切换离线多指令规则模式",
                    )
                )
            }
        }
    }

    fun startMonitoringNetwork() {
        if (networkCallbackRegistered) return
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching {
            cm.registerDefaultNetworkCallback(networkCallback, mainHandler)
            networkCallbackRegistered = true
        }
    }

    fun markMcpReady() {
        if (Looper.myLooper() != mainHandler.looper) {
            mainHandler.post { markMcpReady() }
            return
        }
        if (!prefs.xiaozhiBound) return
        mcpRegistered = true
        if (snapshot.phase == ConnectionPhase.ONLINE) {
            publish(snapshot.copy(mcpReady = true))
        }
    }

    fun onClientStateChanged(state: XiaozhiState) {
        if (Looper.myLooper() != mainHandler.looper) {
            mainHandler.post { if (client.state == state) onClientStateChanged(state) }
            return
        }
        if (!prefs.xiaozhiBound && state != XiaozhiState.DISCONNECTED) return
        when (state) {
            XiaozhiState.CONNECTING -> {
                publish(
                    ConnectionSnapshot(
                        phase = ConnectionPhase.CONNECTING,
                        sessionState = state,
                        detail = "正在秒连小智语音通道…",
                    )
                )
            }
            XiaozhiState.IDLE, XiaozhiState.LISTENING, XiaozhiState.SPEAKING -> {
                publish(
                    ConnectionSnapshot(
                        phase = ConnectionPhase.ONLINE,
                        sessionState = state,
                        detail = state.label,
                        mcpReady = mcpRegistered,
                    )
                )
            }
            XiaozhiState.DISCONNECTED -> {
                mcpRegistered = false
                if (snapshot.phase == ConnectionPhase.ACTIVATING) return
                refreshReadyState()
            }
        }
    }

    /**
     * Checks network & cached OTA credentials without opening an idle WebSocket session.
     * If cached WebSocket URL/token are missing for a bound device, silently refreshes OTA once.
     */
    fun refreshReadyState() {
        if (!prefs.xiaozhiBound) {
            publish(
                ConnectionSnapshot(
                    phase = ConnectionPhase.UNBOUND,
                    detail = "未绑定小智，点此查看绑定教程",
                )
            )
            return
        }
        if (!isNetworkAvailable()) {
            publish(
                ConnectionSnapshot(
                    phase = ConnectionPhase.OFFLINE_FALLBACK,
                    detail = "当前无网络，已切换本地多指令规则兜底",
                )
            )
            return
        }
        publish(
            ConnectionSnapshot(
                phase = ConnectionPhase.READY,
                detail = "小智已就绪 · 点击或方向盘双击/长按即说",
            )
        )
        if (otaClient.getCachedWsUrl().isBlank() || otaClient.getCachedWsToken().isBlank()) {
            requestForBinding(otaClient::checkOta) { ota ->
                if (ota.ok && ota.activation != null) {
                    prefs.xiaozhiBound = false
                    publish(
                        ConnectionSnapshot(
                            phase = ConnectionPhase.UNBOUND,
                            activationCode = ota.activation.code,
                            detail = "绑定状态已过期，请重新绑定小智",
                        )
                    )
                }
            }
        }
    }

    fun openSessionForVoice() {
        if (!prefs.xiaozhiBound) {
            refreshReadyState()
            return
        }
        if (!isNetworkAvailable()) {
            publish(
                ConnectionSnapshot(
                    phase = ConnectionPhase.OFFLINE_FALLBACK,
                    detail = "当前无网络，已切换本地多指令规则兜底",
                )
            )
            return
        }
        val cachedUrl = otaClient.getCachedWsUrl()
        val cachedToken = otaClient.getCachedWsToken()
        val cachedVer = otaClient.getCachedWsVersion()
        if (cachedUrl.isNotBlank() && cachedToken.isNotBlank()) {
            client.connect(cachedUrl, cachedToken, cachedVer, startListeningWhenReady = true)
            return
        }
        requestForBinding(otaClient::checkOta) { ota ->
            if (ota.ok && ota.activation == null && ota.wsUrl.isNotBlank()) {
                client.connect(ota.wsUrl, ota.wsToken, ota.wsVersion, startListeningWhenReady = true)
            } else {
                refreshReadyState()
            }
        }
    }

    fun openSessionForText(utterance: String) {
        if (!prefs.xiaozhiBound || !isNetworkAvailable()) return
        val cachedUrl = otaClient.getCachedWsUrl()
        val cachedToken = otaClient.getCachedWsToken()
        val cachedVer = otaClient.getCachedWsVersion()
        if (cachedUrl.isNotBlank() && cachedToken.isNotBlank()) {
            client.connect(cachedUrl, cachedToken, cachedVer, startListeningWhenReady = false, initialTextUtterance = utterance)
            return
        }
        requestForBinding(otaClient::checkOta) { ota ->
            if (ota.ok && ota.activation == null && ota.wsUrl.isNotBlank()) {
                client.connect(ota.wsUrl, ota.wsToken, ota.wsVersion, startListeningWhenReady = false, initialTextUtterance = utterance)
            }
        }
    }

    /**
     * Fetches OTA config for onboarding/rebinding: emits ACTIVATING(6-digit code) and polls
     * every 3 seconds until bound, then transitions cleanly to READY (no idle goodbye!).
     */
    fun fetchActivationOrConnect(onActivatedCallback: (() -> Unit)? = null) {
        cancelActivationPolling()
        publish(
            ConnectionSnapshot(
                phase = ConnectionPhase.CONNECTING,
                detail = "正在获取小智配置与激活码…",
            )
        )
        requestForBinding(otaClient::checkOta) { ota ->
            if (!ota.ok) {
                onLog("OTA 获取失败：${ota.error}")
                publish(
                    ConnectionSnapshot(
                        phase = if (isNetworkAvailable()) ConnectionPhase.UNBOUND else ConnectionPhase.OFFLINE_FALLBACK,
                        detail = ota.error,
                    )
                )
                return@requestForBinding
            }

            val act = ota.activation
            if (act != null && act.code.isNotBlank()) {
                prefs.xiaozhiBound = false
                onLog("已获取 6 位激活码：【${act.code}】，请打开 xiaozhi.me 绑定")
                publish(
                    ConnectionSnapshot(
                        phase = ConnectionPhase.ACTIVATING,
                        activationCode = act.code,
                        detail = "等待在 xiaozhi.me 输入激活码绑定…",
                    )
                )
                startActivationPolling(act.code, onActivatedCallback)
            } else {
                prefs.xiaozhiBound = true
                onLog("✓ 小智设备已绑定，按需语音通道就绪")
                refreshReadyState()
                onActivatedCallback?.invoke()
            }
        }
    }

    // Accept results on the main thread, serialized with cancellation and local identity reset.
    private fun <T> requestForBinding(request: (XiaozhiIdentity) -> T, complete: (T) -> Unit) {
        val ticket = generation
        val identity = otaClient.getIdentity()
        ioExecutor.execute {
            if (ticket != generation || identity != otaClient.getIdentity()) return@execute
            val result = request(identity)
            mainHandler.post {
                if (ticket == generation && identity == otaClient.getIdentity()) complete(result)
            }
        }
    }

    fun cancelActivationPolling() {
        generation++
        nextPoll?.let(mainHandler::removeCallbacks)
        nextPoll = null
    }

    private fun startActivationPolling(code: String, onActivatedCallback: (() -> Unit)?) {
        var attempt = 0
        val poll = object : Runnable {
            override fun run() {
                nextPoll = null
                attempt++
                requestForBinding(otaClient::pollActivateOnce) { (state, msg) ->
                    when (state) {
                        ActivatePollState.ACTIVATED -> {
                            onLog("✓ $msg！刷新配置后即可随时点击说话")
                            requestForBinding(otaClient::checkOta) {
                                prefs.xiaozhiBound = true
                                refreshReadyState()
                                onActivatedCallback?.invoke()
                            }
                            return@requestForBinding
                        }
                        ActivatePollState.PENDING -> publish(
                            ConnectionSnapshot(
                                phase = ConnectionPhase.ACTIVATING,
                                activationCode = code,
                                detail = "等待 xiaozhi.me 绑定确认中…（第 $attempt 次轮询）",
                            )
                        )
                        ActivatePollState.FAILED -> onLog("激活状态查询失败：$msg")
                    }
                    if (attempt < 100) {
                        nextPoll = this
                        mainHandler.postDelayed(this, if (state == ActivatePollState.PENDING) 3000L else 5000L)
                    }
                }
            }
        }
        poll.run()
    }

    fun isNetworkAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun publish(next: ConnectionSnapshot) {
        snapshot = next
        mainHandler.post { if (snapshot === next) onSnapshotChanged(next) }
    }
}
