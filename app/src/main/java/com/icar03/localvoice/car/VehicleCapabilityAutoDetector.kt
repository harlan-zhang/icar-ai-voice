package com.icar03.localvoice.car

import android.content.Context
import com.icar03.localvoice.model.VehicleCapabilities

data class CapabilityAutoDetectResult(
    val detectedAny: Boolean,
    val modelSummary: String,
    val summary: String,
    val capabilities: VehicleCapabilities,
)

/**
 * Reads Chery / Mengbo factory EOL configuration properties (`ro.mb.project.name`,
 * `ro.mb.can.config`, `ro.mb.can.config.supple`, fallback `persist.mb.can.config`) directly
 * via Android SystemProperties (zero special permission required on head unit!) and decodes
 * every hardware capability bit using [CherySoftConfigDecoder].
 */
object VehicleCapabilityAutoDetector {

    private fun readSystemProperty(key: String): String = runCatching {
        val sp = Class.forName("android.os.SystemProperties")
        val get = sp.getMethod("get", String::class.java, String::class.java)
        (get.invoke(null, key, "") as? String).orEmpty().trim()
    }.getOrDefault("")

    fun probe(@Suppress("UNUSED_PARAMETER") context: Context, fallback: VehicleCapabilities): CapabilityAutoDetectResult {
        val projectName = readSystemProperty("ro.mb.project.name")
            .ifBlank { readSystemProperty("ro.wt.project.name") }
            .ifBlank { readSystemProperty("ro.product.model") }
        val configHex = readSystemProperty("ro.mb.can.config")
            .ifBlank { readSystemProperty("persist.mb.can.config") }
        val suppleHex = readSystemProperty("ro.mb.can.config.supple")

        val decoded = CherySoftConfigDecoder.decode(projectName, configHex, suppleHex)
        if (decoded != null) {
            return CapabilityAutoDetectResult(
                detectedAny = true,
                modelSummary = decoded.modelSummary,
                summary = "✓ 已自动读取原厂下线配置：${decoded.modelSummary}",
                capabilities = decoded.capabilities,
            )
        }

        return CapabilityAutoDetectResult(
            detectedAny = false,
            modelSummary = "",
            summary = "手机/非奇瑞车机未检测到原厂配置码（实车装机将自动识别，当前使用手动预设）",
            capabilities = fallback,
        )
    }
}
