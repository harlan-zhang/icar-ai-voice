package com.icar03.localvoice.model

import org.json.JSONObject

enum class VehicleTrimPreset(val id: String, val label: String, val desc: String) {
    AUTO_DETECTED("auto", "实车自动识别", "已根据车机原厂下线配置码自动匹配本车所有硬件"),
    ICAR03_BASE("base", "两驱标准/进阶", "无座椅加热通风、无方向盘加热、无天窗、无前雾灯"),
    ICAR03_MID("mid", "长续航/悦享版", "含前排座椅加热、无线充电、氛围灯、天窗遮阳帘，无通风/前雾灯"),
    ICAR03_TOP("top", "四驱顶配/智驾", "含前排加热通风按摩、方向盘加热、天窗遮阳帘、360/DVR/氛围灯"),
    CUSTOM("custom", "自定义配置", "按本车实际硬件逐项手动勾选");

    companion object {
        fun fromId(id: String): VehicleTrimPreset =
            values().firstOrNull { it.id == id } ?: ICAR03_BASE
    }
}

/**
 * Hardware capability profile for the current vehicle trim.
 * Drives:
 * 1. Auto-detection from Chery/Mengbo `ro.mb.can.config` across all models (S56/S61/T1N/X50/X70/KP12)
 * 2. Dynamic MCP tool schema pruning (Xiaozhi never sees unsupported hardware)
 * 3. Hard executor gating (even if LLM hallucinates an action, CAN is never sent)
 */
data class VehicleCapabilities(
    val presetId: String = VehicleTrimPreset.ICAR03_BASE.id,
    val frontFogLight: Boolean = false,
    val rearFogLight: Boolean = true,
    val rearWiper: Boolean = true,
    val frontWindHeat: Boolean = false,
    val mirrorHeat: Boolean = true,
    val mirrorFold: Boolean = true,
    val driverSeatHeat: Boolean = false,
    val passengerSeatHeat: Boolean = false,
    val driverSeatVent: Boolean = false,
    val passengerSeatVent: Boolean = false,
    val driverSeatMassage: Boolean = false,
    val passengerSeatMassage: Boolean = false,
    val steeringHeat: Boolean = false,
    val sunroof: Boolean = false,
    val sunshade: Boolean = false,
    val tailgate: Boolean = false,
    val wirelessCharge: Boolean = true,
    val ambientLight: Boolean = true,
    val ionGenerator: Boolean = false,
    val avm360: Boolean = true,
    val dvr: Boolean = false,
) {

    fun isActionSupported(action: VoiceAction): Pair<Boolean, String?> = when (action.type) {
        "fog_light_front" -> if (frontFogLight) true to null else false to "本车未配备前雾灯，已跳过（雨雾天请改用后雾灯）"
        "fog_light_rear" -> if (rearFogLight) true to null else false to "本车未配备后雾灯，已跳过"
        "wiper_rear" -> if (rearWiper) true to null else false to "本车未配备后雨刮，已跳过"
        "front_wind_heat" -> if (frontWindHeat) true to null else false to "本车未配备前风挡电加热，已跳过（可改用前挡除霜）"
        "mirror_heat" -> if (mirrorHeat) true to null else false to "本车未配备外后视镜加热，已跳过"
        "mirror_fold" -> if (mirrorFold) true to null else false to "本车未配备电动折叠后视镜，已跳过"
        "seat_heat" -> {
            val isPassenger = action.params["seat"]?.toString() == "passenger"
            val ok = if (isPassenger) passengerSeatHeat else driverSeatHeat
            val label = if (isPassenger) "副驾座椅加热" else "主驾座椅加热"
            if (ok) true to null else false to "本车未配备$label，已跳过（可改用调高空调温度）"
        }
        "seat_vent" -> {
            val isPassenger = action.params["seat"]?.toString() == "passenger"
            val ok = if (isPassenger) passengerSeatVent else driverSeatVent
            val label = if (isPassenger) "副驾座椅通风" else "主驾座椅通风"
            if (ok) true to null else false to "本车未配备$label，已跳过（可改用调低空调温度）"
        }
        "seat_massage" -> {
            val isPassenger = action.params["seat"]?.toString() == "passenger"
            val ok = if (isPassenger) passengerSeatMassage else driverSeatMassage
            val label = if (isPassenger) "副驾座椅按摩" else "主驾座椅按摩"
            if (ok) true to null else false to "本车未配备$label，已跳过"
        }
        "steering_heat" -> if (steeringHeat) true to null else false to "本车未配备方向盘加热，已跳过"
        "sunroof" -> if (sunroof) true to null else false to "本车未配备电动天窗，已跳过"
        "sunshade" -> if (sunshade) true to null else false to "本车未配备电动遮阳帘，已跳过"
        "tailgate" -> if (tailgate) true to null else false to "本车未配备电动尾门，已跳过"
        "wireless_charge" -> if (wirelessCharge) true to null else false to "本车未配备手机无线充电，已跳过"
        "ambient_light" -> if (ambientLight) true to null else false to "本车未配备氛围灯，已跳过"
        "hvac_ion" -> if (ionGenerator) true to null else false to "本车未配备等离子/负离子发生器，已跳过"
        "avm_360" -> if (avm360) true to null else false to "本车未配备 360° 全景影像，已跳过"
        "dvr_snap" -> if (dvr) true to null else false to "本车未配备原厂行车记录仪，已跳过"
        else -> true to null
    }

    fun supportedActionTypes(): List<String> = buildList {
        // Wipers & Defrost & Fog
        add("wiper_front")
        if (rearWiper) add("wiper_rear")
        add("wiper_maint")
        if (mirrorHeat) add("mirror_heat")
        add("defrost_front")
        if (frontWindHeat) add("front_wind_heat")
        if (rearFogLight) add("fog_light_rear")
        if (frontFogLight) add("fog_light_front")
        // HVAC
        add("hvac_power")
        add("hvac_ac")
        add("hvac_auto")
        add("hvac_temp")
        add("hvac_fan")
        add("hvac_recirc")
        add("hvac_fan_dir")
        add("hvac_dual")
        if (ionGenerator) add("hvac_ion")
        // Seats & Steering
        if (driverSeatHeat || passengerSeatHeat) add("seat_heat")
        if (driverSeatVent || passengerSeatVent) add("seat_vent")
        if (driverSeatMassage || passengerSeatMassage) add("seat_massage")
        if (steeringHeat) add("steering_heat")
        // Body, Doors, Windows, Roof, Tailgate
        add("window")
        if (sunroof) add("sunroof")
        if (sunshade) add("sunshade")
        if (tailgate) add("tailgate")
        if (mirrorFold) add("mirror_fold")
        add("door_lock")
        // Lights & Cabin Convenience
        add("dome_light")
        if (ambientLight) add("ambient_light")
        add("headlight_hma")
        if (wirelessCharge) add("wireless_charge")
        add("screen_brightness")
        add("off_screen")
        // Smart Modes & Assist
        if (avm360) add("avm_360")
        if (dvr) add("dvr_snap")
        add("drive_mode")
        add("auto_hold")
        add("sentinel_mode")
        add("car_wash_mode")
        add("camping_mode")
        add("pet_mode")
    }

    fun unsupportedFeatureNames(): List<String> = buildList {
        if (!frontFogLight) add("前雾灯")
        if (!rearFogLight) add("后雾灯")
        if (!rearWiper) add("后雨刮")
        if (!frontWindHeat) add("前风挡电加热")
        if (!mirrorHeat) add("后视镜加热")
        if (!mirrorFold) add("后视镜折叠")
        if (!driverSeatHeat && !passengerSeatHeat) {
            add("座椅加热")
        } else {
            if (!driverSeatHeat) add("主驾座椅加热")
            if (!passengerSeatHeat) add("副驾座椅加热")
        }
        if (!driverSeatVent && !passengerSeatVent) {
            add("座椅通风")
        } else {
            if (!driverSeatVent) add("主驾座椅通风")
            if (!passengerSeatVent) add("副驾座椅通风")
        }
        if (!driverSeatMassage && !passengerSeatMassage) {
            add("座椅按摩")
        }
        if (!steeringHeat) add("方向盘加热")
        if (!sunroof) add("电动天窗")
        if (!sunshade) add("电动遮阳帘")
        if (!tailgate) add("电动尾门")
        if (!wirelessCharge) add("无线充电")
        if (!ambientLight) add("氛围灯")
        if (!ionGenerator) add("负离子净化")
        if (!avm360) add("360影像")
        if (!dvr) add("原厂记录仪")
    }

    fun toJsonString(): String = JSONObject().apply {
        put("presetId", presetId)
        put("frontFogLight", frontFogLight)
        put("rearFogLight", rearFogLight)
        put("rearWiper", rearWiper)
        put("frontWindHeat", frontWindHeat)
        put("mirrorHeat", mirrorHeat)
        put("mirrorFold", mirrorFold)
        put("driverSeatHeat", driverSeatHeat)
        put("passengerSeatHeat", passengerSeatHeat)
        put("driverSeatVent", driverSeatVent)
        put("passengerSeatVent", passengerSeatVent)
        put("driverSeatMassage", driverSeatMassage)
        put("passengerSeatMassage", passengerSeatMassage)
        put("steeringHeat", steeringHeat)
        put("sunroof", sunroof)
        put("sunshade", sunshade)
        put("tailgate", tailgate)
        put("wirelessCharge", wirelessCharge)
        put("ambientLight", ambientLight)
        put("ionGenerator", ionGenerator)
        put("avm360", avm360)
        put("dvr", dvr)
    }.toString()

    companion object {
        fun forPreset(preset: VehicleTrimPreset): VehicleCapabilities = when (preset) {
            VehicleTrimPreset.ICAR03_BASE, VehicleTrimPreset.AUTO_DETECTED -> VehicleCapabilities(
                presetId = preset.id,
                frontFogLight = false,
                rearFogLight = true,
                rearWiper = true,
                frontWindHeat = false,
                mirrorHeat = true,
                mirrorFold = true,
                driverSeatHeat = false,
                passengerSeatHeat = false,
                driverSeatVent = false,
                passengerSeatVent = false,
                driverSeatMassage = false,
                passengerSeatMassage = false,
                steeringHeat = false,
                sunroof = false,
                sunshade = false,
                tailgate = false,
                wirelessCharge = true,
                ambientLight = true,
                ionGenerator = false,
                avm360 = true,
                dvr = false,
            )
            VehicleTrimPreset.ICAR03_MID -> VehicleCapabilities(
                presetId = preset.id,
                frontFogLight = false,
                rearFogLight = true,
                rearWiper = true,
                frontWindHeat = false,
                mirrorHeat = true,
                mirrorFold = true,
                driverSeatHeat = true,
                passengerSeatHeat = true,
                driverSeatVent = false,
                passengerSeatVent = false,
                driverSeatMassage = false,
                passengerSeatMassage = false,
                steeringHeat = false,
                sunroof = true,
                sunshade = true,
                tailgate = false,
                wirelessCharge = true,
                ambientLight = true,
                ionGenerator = false,
                avm360 = true,
                dvr = false,
            )
            VehicleTrimPreset.ICAR03_TOP -> VehicleCapabilities(
                presetId = preset.id,
                frontFogLight = false,
                rearFogLight = true,
                rearWiper = true,
                frontWindHeat = false,
                mirrorHeat = true,
                mirrorFold = true,
                driverSeatHeat = true,
                passengerSeatHeat = true,
                driverSeatVent = true,
                passengerSeatVent = true,
                driverSeatMassage = true,
                passengerSeatMassage = true,
                steeringHeat = true,
                sunroof = true,
                sunshade = true,
                tailgate = false,
                wirelessCharge = true,
                ambientLight = true,
                ionGenerator = true,
                avm360 = true,
                dvr = true,
            )
            VehicleTrimPreset.CUSTOM -> forPreset(VehicleTrimPreset.ICAR03_BASE).copy(presetId = preset.id)
        }

        fun fullForTesting(): VehicleCapabilities = VehicleCapabilities(
            presetId = VehicleTrimPreset.CUSTOM.id,
            frontFogLight = true,
            rearFogLight = true,
            rearWiper = true,
            frontWindHeat = true,
            mirrorHeat = true,
            mirrorFold = true,
            driverSeatHeat = true,
            passengerSeatHeat = true,
            driverSeatVent = true,
            passengerSeatVent = true,
            driverSeatMassage = true,
            passengerSeatMassage = true,
            steeringHeat = true,
            sunroof = true,
            sunshade = true,
            tailgate = true,
            wirelessCharge = true,
            ambientLight = true,
            ionGenerator = true,
            avm360 = true,
            dvr = true,
        )

        fun fromJsonString(raw: String?): VehicleCapabilities {
            if (raw.isNullOrBlank()) return forPreset(VehicleTrimPreset.ICAR03_BASE)
            return runCatching {
                val obj = JSONObject(raw)
                VehicleCapabilities(
                    presetId = obj.optString("presetId", VehicleTrimPreset.ICAR03_BASE.id),
                    frontFogLight = obj.optBoolean("frontFogLight", false),
                    rearFogLight = obj.optBoolean("rearFogLight", true),
                    rearWiper = obj.optBoolean("rearWiper", true),
                    frontWindHeat = obj.optBoolean("frontWindHeat", false),
                    mirrorHeat = obj.optBoolean("mirrorHeat", true),
                    mirrorFold = obj.optBoolean("mirrorFold", true),
                    driverSeatHeat = obj.optBoolean("driverSeatHeat", false),
                    passengerSeatHeat = obj.optBoolean("passengerSeatHeat", false),
                    driverSeatVent = obj.optBoolean("driverSeatVent", false),
                    passengerSeatVent = obj.optBoolean("passengerSeatVent", false),
                    driverSeatMassage = obj.optBoolean("driverSeatMassage", false),
                    passengerSeatMassage = obj.optBoolean("passengerSeatMassage", false),
                    steeringHeat = obj.optBoolean("steeringHeat", false),
                    sunroof = obj.optBoolean("sunroof", false),
                    sunshade = obj.optBoolean("sunshade", false),
                    tailgate = obj.optBoolean("tailgate", false),
                    wirelessCharge = obj.optBoolean("wirelessCharge", true),
                    ambientLight = obj.optBoolean("ambientLight", true),
                    ionGenerator = obj.optBoolean("ionGenerator", false),
                    avm360 = obj.optBoolean("avm360", true),
                    dvr = obj.optBoolean("dvr", false),
                )
            }.getOrElse { forPreset(VehicleTrimPreset.ICAR03_BASE) }
        }
    }
}
