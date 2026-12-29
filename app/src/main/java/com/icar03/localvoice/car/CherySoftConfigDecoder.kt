package com.icar03.localvoice.car

import com.icar03.localvoice.model.VehicleCapabilities
import com.icar03.localvoice.model.VehicleTrimPreset

data class DecodedVehicleConfig(
    val detected: Boolean,
    val projectName: String,
    val modelSummary: String,
    val capabilities: VehicleCapabilities,
)

/**
 * Pure-Kotlin 1:1 port of Chery / Mengbo's official `SoftConfigManager` (`ro.mb.can.config` +
 * `ro.mb.can.config.supple`) EOL bit decoder.
 *
 * Automatically adapts hardware capabilities across ALL Chery / iCAR / Jetour Mengbo models:
 * - iCAR 03 / iCAR 03T (`S56*`)
 * - S61 (`S61*`)
 * - Tiggo / Jetour (`T1N*`, `T1N_FL3`, `T1NPHEV`, `X50*`, `X70*`, `X95/X90*`, `KP12*`, `S51*`)
 */
object CherySoftConfigDecoder {

    /**
     * Exact port of `SoftConfigManager.getSoftConfigCodeByte()`:
     * Each 2-char hex byte is expanded LSB-first (bit 0..7).
     */
    fun decodeHexToBits(hexConfig: String): List<Int> {
        val clean = hexConfig.trim().replace(" ", "")
        if (clean.length < 2) return emptyList()
        val bits = ArrayList<Int>(clean.length * 4)
        var i = 0
        while (i + 1 < clean.length) {
            val hi = Character.digit(clean[i], 16)
            val lo = Character.digit(clean[i + 1], 16)
            if (hi < 0 || lo < 0) return emptyList()
            val byteVal = (hi shl 4) or lo
            for (b in 0 until 8) {
                bits.add((byteVal shr b) and 1)
            }
            i += 2
        }
        return bits
    }

    fun isBitSet(bits: List<Int>, index: Int): Boolean =
        index in bits.indices && bits[index] > 0

    /** Exact port of `getConfigStr(getSoftConfig(index, length))` (MSB-first binary string). */
    fun readField(bits: List<Int>, index: Int, length: Int): String {
        if (length <= 0) return ""
        val sb = StringBuilder(length)
        for (i in length - 1 downTo 0) {
            val pos = index + i
            sb.append(if (pos in bits.indices) bits[pos] else 0)
        }
        return sb.toString()
    }

    fun decode(
        projectNameRaw: String,
        configHex: String,
        suppleHex: String = "",
    ): DecodedVehicleConfig? {
        val combined = configHex.trim() + suppleHex.trim()
        if (combined.length < 16) return null
        // All-F indicates unprogrammed factory placeholder
        if (combined.all { it == 'F' || it == 'f' || it == '0' }) return null

        val bits = decodeHexToBits(combined)
        if (bits.size < 64) return null

        val proj = projectNameRaw.trim().uppercase()
        val isS56 = proj.startsWith("S56")
        val isS61 = proj.startsWith("S61")
        val isS51 = proj.startsWith("S51")
        val isKP12 = proj.startsWith("KP12")
        val isX50 = proj.startsWith("X50")
        val isX70 = proj.startsWith("X70")
        val isX90 = proj.startsWith("X95") || proj.startsWith("X90")
        val isT1NPhev = proj.contains("T1NPHEV") || proj.contains("T1N_PHEV")
        val isT1NFl3 = proj.contains("T1N_FL3") || proj.contains("T1N6155FL3")

        val frontFog = if (isS56) isBitSet(bits, 290) else false
        val rearFog = true // GB mandatory
        val rearWiper = true // SUV standard (note bit 260 is reverse linkage, not physical wiper)

        val driverSeatHeat = when {
            isS56 || isS61 -> isBitSet(bits, 210)
            isKP12 -> isBitSet(bits, 52)
            else -> isBitSet(bits, 18)
        }
        val passengerSeatHeat = when {
            isS56 || isS61 -> isBitSet(bits, 218)
            else -> isBitSet(bits, 215)
        }
        val driverSeatVent = when {
            isS56 || isS61 -> isBitSet(bits, 212)
            isKP12 -> isBitSet(bits, 53)
            else -> isBitSet(bits, 17)
        }
        val passengerSeatVent = when {
            isS56 || isS61 -> isBitSet(bits, 220)
            else -> isBitSet(bits, 214)
        }
        val driverSeatMassage = when {
            isS56 -> isBitSet(bits, 211)
            else -> false
        }
        val passengerSeatMassage = when {
            isS56 || isS61 -> isBitSet(bits, 219)
            else -> false
        }
        val steeringHeat = when {
            isS56 || isS61 -> isBitSet(bits, 316)
            isT1NPhev -> isBitSet(bits, 218)
            isS51 -> isBitSet(bits, 27)
            isKP12 -> isBitSet(bits, 69)
            else -> isBitSet(bits, 107)
        }
        val frontWindHeat = when {
            isS56 || isS61 -> isBitSet(bits, 228)
            isT1NPhev -> isBitSet(bits, 219)
            isKP12 -> isBitSet(bits, 91)
            else -> false
        }
        val mirrorHeat = when {
            isS56 || isS61 -> isBitSet(bits, 266)
            isKP12 -> isBitSet(bits, 18)
            else -> true
        }
        val mirrorFold = when {
            isS56 || isS61 -> isBitSet(bits, 268)
            isS51 -> isBitSet(bits, 15)
            isKP12 -> isBitSet(bits, 17)
            else -> isBitSet(bits, 60)
        }
        val hasSkylight = when {
            isS56 || isS61 -> readField(bits, 206, 2) != "00"
            else -> isBitSet(bits, 96)
        }
        val tailgate = when {
            isX90 -> false
            isS61 -> readField(bits, 254, 2) != "00"
            else -> isBitSet(bits, 19)
        }
        val wirelessCharge = when {
            isS56 || isS61 -> isBitSet(bits, 319)
            isS51 -> isBitSet(bits, 0)
            isKP12 -> isBitSet(bits, 54)
            else -> isBitSet(bits, 28)
        }
        val ambientLight = when {
            isS56 || isS61 -> readField(bits, 330, 2) != "00"
            isX50 || isT1NPhev || isT1NFl3 -> readField(bits, 37, 2) != "00"
            isS51 -> isBitSet(bits, 1)
            else -> isBitSet(bits, 37)
        }
        val ionGenerator = when {
            isS56 || isS61 -> isBitSet(bits, 348)
            else -> isBitSet(bits, 208)
        }
        val avm360 = when {
            isS56 || isS61 -> isBitSet(bits, 376)
            isT1NPhev -> isBitSet(bits, 152)
            else -> true
        }
        val dvr = when {
            isS56 || isS61 -> isBitSet(bits, 426)
            isS51 -> isBitSet(bits, 17)
            else -> isBitSet(bits, 81)
        }

        val summary = buildModelSummary(proj, bits, isS56)

        val caps = VehicleCapabilities(
            presetId = VehicleTrimPreset.AUTO_DETECTED.id,
            frontFogLight = frontFog,
            rearFogLight = rearFog,
            rearWiper = rearWiper,
            frontWindHeat = frontWindHeat,
            mirrorHeat = mirrorHeat,
            mirrorFold = mirrorFold,
            driverSeatHeat = driverSeatHeat,
            passengerSeatHeat = passengerSeatHeat,
            driverSeatVent = driverSeatVent,
            passengerSeatVent = passengerSeatVent,
            driverSeatMassage = driverSeatMassage,
            passengerSeatMassage = passengerSeatMassage,
            steeringHeat = steeringHeat,
            sunroof = hasSkylight,
            sunshade = hasSkylight,
            tailgate = tailgate,
            wirelessCharge = wirelessCharge,
            ambientLight = ambientLight,
            ionGenerator = ionGenerator,
            avm360 = avm360,
            dvr = dvr,
        )

        return DecodedVehicleConfig(
            detected = true,
            projectName = proj.ifBlank { "UNKNOWN" },
            modelSummary = summary,
            capabilities = caps,
        )
    }

    private fun buildModelSummary(proj: String, bits: List<Int>, isS56: Boolean): String {
        if (!isS56) return "车型 $proj（已按原厂下线配置码自动适配）"
        val driveStr = when (readField(bits, 20, 4)) {
            "0000" -> "纯电前驱"
            "0001" -> "纯电后驱"
            "0010" -> "纯电四驱"
            "0011" -> "增程前驱"
            "0100" -> "增程后驱"
            "0101" -> "增程四驱"
            else -> "纯电"
        }
        val rangeStr = when (readField(bits, 24, 5)) {
            "00000" -> "301km"
            "00001" -> "401km"
            "00010" -> "501km"
            "00011" -> "510km"
            "00100" -> "600km"
            "00101" -> "620km"
            "00110" -> "730km"
            "00111" -> "472km"
            "01000" -> "520km"
            else -> ""
        }
        val brand = if (proj.contains("03T")) "iCAR 03T" else "iCAR 03"
        return listOf(brand, "($proj)", driveStr, rangeStr).filter { it.isNotBlank() }.joinToString(" · ")
    }
}
