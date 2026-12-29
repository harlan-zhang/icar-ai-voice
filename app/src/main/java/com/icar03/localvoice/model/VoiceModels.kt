package com.icar03.localvoice.model

enum class CoordinateSystem(val amapDev: Int) {
    GCJ02(0), WGS84(1)
}

data class PoiPlace(
    val name: String,
    val aliases: List<String> = emptyList(),
    val address: String = "",
    val lat: Double? = null,
    val lon: Double? = null,
    val coordinateSystem: CoordinateSystem = CoordinateSystem.GCJ02,
) {
    val hasCoordinates get() = lat != null && lon != null && validCoordinates(lat, lon)
    val coordinateText get() = if (hasCoordinates) "$lat, $lon" else ""

    /** Editing a name, an alias or just coordinate formatting must keep the original datum. */
    fun withManualPoint(point: Pair<Double, Double>?): PoiPlace {
        if (lat == point?.first && lon == point?.second) return this
        return copy(lat = point?.first, lon = point?.second, address = "", coordinateSystem = CoordinateSystem.GCJ02)
    }

    companion object {
        fun validCoordinates(lat: Double, lon: Double) = lat in -90.0..90.0 && lon in -180.0..180.0
    }
}

data class PoiMatch(
    val place: PoiPlace,
    val score: Double,
    val matchedTerm: String,
)

data class VoiceAction(
    val type: String,
    val params: Map<String, Any?> = emptyMap(),
)

data class LlmGenResult(
    val ok: Boolean,
    val text: String,
    val error: String = "",
    val promptTokens: Int = 0,
    val generatedTokens: Int = 0,
    val promptMs: Long = 0L,
    val genMs: Long = 0L,
    val tokPerSec: Double = 0.0,
)

data class ParseResult(
    val actions: List<VoiceAction>,
    val reply: String,
    val engine: String,
    val rawOutput: String = "",
    val llmMetrics: LlmGenResult? = null,
)

data class ActionExecutionResult(
    val action: VoiceAction,
    val ok: Boolean,
    val dryRun: Boolean,
    val message: String,
)

data class PipelineResult(
    val transcript: String,
    val asrMs: Long,
    val parseResult: ParseResult,
    val executions: List<ActionExecutionResult>,
    val totalMs: Long,
)
