package com.icar03.localvoice.car

import com.icar03.localvoice.model.ActionExecutionResult
import com.icar03.localvoice.model.CoordinateSystem
import com.icar03.localvoice.model.PoiPlace
import com.icar03.localvoice.model.VehicleCapabilities
import com.icar03.localvoice.model.VoiceAction
import java.util.Locale

/**
 * Executes a batch of parsed VoiceActions sequentially over VirtualCarService AIDL
 * and AmapNavigator. Includes:
 * - Vehicle hardware capability gate (blocks unsupported trim features across all models)
 * - Driving safety guard: reads GEAR_SELECTION (#597) and blocks high-risk P-gear-only actions
 * - Sensitive action metadata for voice/UI secondary confirmation (tailgate, sunroof, unlock, etc.)
 * - Verified OEM signal IDs & value ranges from S56_202306161348.csv & virtual_data.xml
 */
class VoiceVehicleExecutor(
    private val transport: VirtualCarTransport,
    private val navigator: NavigationLauncher? = null,
    private val interActionDelayMs: Long = 80L,
    private val safetyGuardProvider: () -> Boolean = { true },
    private val capabilitiesProvider: () -> VehicleCapabilities = { VehicleCapabilities.fullForTesting() },
) {

    companion object {
        // Climate & Defrost
        const val SIG_HVAC_POWER_ON = 257
        const val SIG_HVAC_AC_ON = 258
        const val SIG_HVAC_AUTO_ON = 260
        const val SIG_HVAC_FAN_DIR = 261
        const val SIG_HVAC_DEFROSTER = 263
        const val SIG_HVAC_DUAL_STATE = 264
        const val SIG_HVAC_TEMP_SET = 265
        const val SIG_HVAC_FAN_SPEED = 266
        const val SIG_HVAC_ION_GEN = 270
        const val SIG_HVAC_IN_OUT_TEMP = 272
        const val SIG_HVAC_RECIRC_MODE = 280
        const val SIG_HVAC_VENT_ON = 281

        // Seats & Steering Wheel
        const val SIG_SEAT_DRIVER_CLIMATE = 530
        const val SIG_SEAT_PASSENGER_CLIMATE = 531
        const val SIG_STEERING_HEAT = 540
        const val SIG_SEAT_DRIVER_MASSAGE = 577
        const val SIG_SEAT_PASSENGER_MASSAGE = 578

        // Wiper, Lights, Mirrors, Windows, Sunroof, Tailgate, Lock
        const val SIG_MIRROR_FOLD = 523
        const val SIG_WINDOW_POS = 535
        const val SIG_SUNROOF_POS = 536
        const val SIG_SUNSHADE_POS = 537
        const val SIG_TAILGATE_POS = 538
        const val SIG_REAR_FOG_LIGHT = 542
        const val SIG_HEADLIGHT_HMA = 548
        const val SIG_ATMO_LIGHT_ON = 552
        const val SIG_WIRELESS_CHARGE = 568
        const val SIG_DOME_LIGHT = 596
        const val SIG_WIPER_FRONT = 608
        const val SIG_WIPER_REAR = 609
        const val SIG_WIPER_MAINT = 671
        const val SIG_FOG_LIGHT_STATE = 688
        const val SIG_FRONT_WIND_HEAT = 690
        const val SIG_DOOR_LOCK_REQ = 1045

        // Driving, Smart Modes, Display, AVM, DVR
        const val SIG_DRIVE_MODE = 513
        const val SIG_AUTO_HOLD = 515
        const val SIG_DVR_SNAP = 637
        const val SIG_CAMPING_MODE = 710
        const val SIG_DISPLAY_BRIGHTNESS = 794
        const val SIG_OFF_SCREEN = 865
        const val SIG_AVM_REQUEST = 1034
        const val SIG_PET_MODE = 1282
        const val SIG_CAR_WASH_MODE = 1283
        const val SIG_SENTINEL_SETTING = 1285

        // Read-only telemetry & gear (verified from icar03-noa-overlay VirtualCarClient)
        const val SIG_GEAR = 597
        const val GEAR_D = 1
        const val GEAR_R = 9
        const val GEAR_N = 10
        const val GEAR_P = 11
        val NON_PARK_GEARS = setOf(GEAR_D, GEAR_R, GEAR_N)

        const val SIG_RANGE_KM = 771
        const val SIG_EV_BATTERY_SOC = 774

        // Areas (decimal)
        const val AREA_GLOBAL = 0
        const val AREA_TEMP_IN = 1
        const val AREA_TEMP_OUT = 2
        const val AREA_DEFROST_FRONT = 1
        const val AREA_DEFROST_REAR = 2
        const val AREA_DRIVER = 4096    // 0x1000
        const val AREA_PASSENGER = 8192 // 0x2000
        val WINDOW_AREAS = listOf(16, 64, 256, 1024) // FL, FR, RL, RR

        const val VAL_OFF = 1
        const val VAL_ACTIVE = 2

        private val SWITCH_OFF_TOKENS = setOf(
            "false", "0", "off", "no", "close", "closed", "stop",
            "disable", "disabled", "unfold", "unlock", "unlocked",
            "关", "关闭", "停", "停止", "展开", "解锁",
        )
        private val SWITCH_ON_TOKENS = setOf(
            "true", "1", "on", "yes", "open", "start",
            "enable", "enabled", "fold", "lock", "locked",
            "开", "打开", "开启", "折叠", "落锁",
        )
        private val WIPER_ON_MODES = setOf("low", "high", "auto", "mid", "fast", "slow")
        private val FALLBACK_TEXT_KEYS = listOf("mode", "action", "state")
        private val FALLBACK_VALUE_KEYS = listOf("value", "level")

        private fun parseSwitchToken(
            raw: Any?,
            openMeansOff: Boolean = false,
            allowWiperModes: Boolean = false,
        ): Boolean? = when (raw) {
            is Boolean -> raw
            is Number -> raw.toDouble() != 0.0
            is String -> {
                val token = raw.trim().lowercase(Locale.ROOT)
                when {
                    token.isEmpty() -> null
                    token == "open" && openMeansOff -> false
                    token in SWITCH_OFF_TOKENS -> false
                    token in SWITCH_ON_TOKENS -> true
                    allowWiperModes && token in WIPER_ON_MODES -> true
                    else -> null
                }
            }
            else -> null
        }

        internal fun resolveSwitchOn(
            params: Map<String, Any?>,
            primaryKey: String = "on",
            defaultValue: Boolean = true,
        ): Boolean {
            val openMeansOff = primaryKey == "fold" || primaryKey == "lock"
            parseSwitchToken(params[primaryKey], openMeansOff = openMeansOff)?.let { return it }
            if (primaryKey != "on") {
                parseSwitchToken(params["on"], openMeansOff = openMeansOff)?.let { return it }
            }
            for (key in FALLBACK_TEXT_KEYS) {
                parseSwitchToken(
                    raw = params[key],
                    openMeansOff = openMeansOff,
                    allowWiperModes = key == "mode",
                )?.let { return it }
            }
            for (key in FALLBACK_VALUE_KEYS) {
                val raw = params[key] ?: continue
                when (raw) {
                    is Boolean -> return raw
                    is Number -> {
                        val d = raw.toDouble()
                        if (d == 0.0) return false
                        if (d > 0.0) return true
                    }
                    is String -> parseSwitchToken(raw, openMeansOff = openMeansOff)?.let { return it }
                }
            }
            return defaultValue
        }

        /**
         * Returns a human-readable confirmation reason when an action is sensitive and should
         * require secondary confirmation before executing (via voice or UI dialog).
         * Returns null for normal/safe actions.
         */
        fun needsConfirmation(action: VoiceAction): String? = when (action.type) {
            "tailgate" -> {
                val act = action.params["action"]?.toString()?.lowercase() ?: "open"
                if (act == "close") "关闭电动尾门（请确认尾门下方无人或障碍物）"
                else "打开电动尾门（请确认车尾无障碍物且上方无限高）"
            }
            "sunroof" -> {
                val act = action.params["action"]?.toString()?.lowercase() ?: "tilt"
                when (act) {
                    "close" -> "关闭电动天窗（请确认天窗无异物防夹）"
                    "open" -> "完全打开电动天窗（请确认未在下雨且车顶安全）"
                    else -> "翘起电动天窗（请确认未在下雨）"
                }
            }
            "door_lock" -> {
                val lock = resolveSwitchOn(action.params, primaryKey = "lock")
                if (!lock) "解锁中控车门（请确认车辆已停稳且周围安全）" else null
            }
            "wiper_maint" -> {
                if (resolveSwitchOn(action.params)) "开启雨刮维修立起模式（请确认车辆已挂 P 挡）" else null
            }
            "car_wash_mode" -> {
                if (resolveSwitchOn(action.params)) "开启洗车模式（将自动关窗折叠后视镜）" else null
            }
            "camping_mode" -> {
                if (resolveSwitchOn(action.params)) "开启露营模式" else null
            }
            "pet_mode" -> {
                if (resolveSwitchOn(action.params)) "开启宠物模式" else null
            }
            else -> null
        }
    }

    fun executeBatch(actions: List<VoiceAction>, dryRun: Boolean = true): List<ActionExecutionResult> {
        val results = mutableListOf<ActionExecutionResult>()
        actions.forEachIndexed { idx, action ->
            if (idx > 0 && !dryRun && interActionDelayMs > 0L) {
                runCatching { Thread.sleep(interActionDelayMs) }
            }
            results.add(executeSingle(action, dryRun))
        }
        return results
    }

    fun executeSingle(action: VoiceAction, dryRun: Boolean = true): ActionExecutionResult {
        if (action.type == "navigate") {
            val dest = action.params["destination"]?.toString()?.trim().orEmpty()
            if (dest.isEmpty()) {
                return ActionExecutionResult(action, false, dryRun, "缺少导航目的地")
            }
            val lat = (action.params["lat"] as? Number)?.toDouble()
            val lon = (action.params["lon"] as? Number)?.toDouble()
            val source = action.params["coordinateSystem"] ?: CoordinateSystem.GCJ02.name
            val system = CoordinateSystem.entries.find { it.name == source }
                ?: return ActionExecutionResult(action, false, dryRun, "无法识别坐标系")
            val place = PoiPlace(dest, lat = lat, lon = lon, coordinateSystem = system)
            if ((lat != null || lon != null) && !place.hasCoordinates) {
                return ActionExecutionResult(action, false, dryRun, "目的地坐标无效")
            }
            val corrected = action.params["corrected"] == true
            val rawQuery = action.params["rawQuery"]?.toString().orEmpty()
            val corrTag = if (corrected && rawQuery.isNotEmpty()) "（已从「$rawQuery」纠偏）" else ""
            if (dryRun) {
                return ActionExecutionResult(action, true, true, "[演练] 原生高德导航至「$dest」$corrTag")
            }
            val nav = navigator ?: return ActionExecutionResult(action, false, false, "未注入导航组件")
            return nav.launchNavigation(place).fold(
                onSuccess = { ActionExecutionResult(action, true, false, "$it$corrTag") },
                onFailure = { ActionExecutionResult(action, false, false, "拉起高德失败: ${it.message}") }
            )
        }

        val (supported, unsupportedReason) = capabilitiesProvider().isActionSupported(action)
        if (!supported) {
            return ActionExecutionResult(
                action = action,
                ok = false,
                dryRun = dryRun,
                message = unsupportedReason ?: "本车未配备该硬件功能(${action.type})，已跳过",
            )
        }

        if (!dryRun && !transport.isConnected()) {
            return ActionExecutionResult(action, false, false, "VirtualCarService 未连接，跳过 ${action.type}")
        }

        return runCatching {
            when (action.type) {
                "wiper_front" -> {
                    val rawMode = (action.params["mode"] as? String)?.trim()?.lowercase(Locale.ROOT).orEmpty()
                    val mode = when {
                        rawMode.isNotEmpty() -> rawMode
                        !resolveSwitchOn(action.params) -> "off"
                        else -> "low"
                    }
                    val value = when (mode) {
                        "off", "close", "closed", "stop", "false", "0", "关", "关闭", "停", "停止" -> 1
                        "high", "fast" -> 3
                        "auto" -> 4
                        else -> 2
                    }
                    val labelMode = if (value == 1) "off" else mode
                    sendIntOrDry(action, SIG_WIPER_FRONT, AREA_GLOBAL, value, "前雨刮($labelMode)", dryRun)
                }

                "wiper_rear" -> {
                    val on = resolveSwitchOn(action.params)
                    val desired = if (on) VAL_ACTIVE else VAL_OFF
                    val stateLabel = if (on) "开" else "关"
                    if (dryRun) {
                        sendIntOrDry(action, SIG_WIPER_REAR, AREA_GLOBAL, VAL_ACTIVE, "后雨刮($stateLabel)", true)
                    } else {
                        // Verified from Chery MB_CarSettings oatdump: CAN #609 readback is 1=OFF / 2=ON,
                        // while write is a momentary toggle pulse (always send 2; 1 is ignored by BCM).
                        val current = runCatching { transport.getInt(SIG_WIPER_REAR, AREA_GLOBAL) }.getOrNull()
                        if (current == desired) {
                            ActionExecutionResult(
                                action = action,
                                ok = true,
                                dryRun = false,
                                message = "后雨刮已处于${if (on) "开启" else "关闭"}状态 [sig=$SIG_WIPER_REAR,area=$AREA_GLOBAL,cur=$current]",
                            )
                        } else {
                            sendIntOrDry(action, SIG_WIPER_REAR, AREA_GLOBAL, VAL_ACTIVE, "后雨刮($stateLabel)", false)
                        }
                    }
                }

                "wiper_maint" -> {
                    val on = resolveSwitchOn(action.params)
                    if (on) blockIfNonPark(action, "开启雨刮维修模式", dryRun)?.let { return it }
                    sendIntOrDry(action, SIG_WIPER_MAINT, AREA_GLOBAL, if (on) VAL_ACTIVE else VAL_OFF, "雨刮维修模式(${if (on) "开" else "关"})", dryRun)
                }

                "mirror_heat", "defrost_rear" -> {
                    val on = resolveSwitchOn(action.params)
                    sendIntOrDry(action, SIG_HVAC_DEFROSTER, AREA_DEFROST_REAR, if (on) VAL_ACTIVE else VAL_OFF, "后视镜加热/后除霜(${if (on) "开" else "关"})", dryRun)
                }

                "defrost_front" -> {
                    val on = resolveSwitchOn(action.params)
                    sendIntOrDry(action, SIG_HVAC_DEFROSTER, AREA_DEFROST_FRONT, if (on) VAL_ACTIVE else VAL_OFF, "前挡除霜(${if (on) "开" else "关"})", dryRun)
                }

                "front_wind_heat" -> {
                    val on = resolveSwitchOn(action.params)
                    sendIntOrDry(action, SIG_FRONT_WIND_HEAT, AREA_GLOBAL, if (on) VAL_ACTIVE else VAL_OFF, "前风挡电加热(${if (on) "开" else "关"})", dryRun)
                }

                "fog_light_rear" -> {
                    val on = resolveSwitchOn(action.params)
                    sendIntOrDry(action, SIG_REAR_FOG_LIGHT, AREA_GLOBAL, if (on) VAL_ACTIVE else VAL_OFF, "后雾灯(${if (on) "开" else "关"})", dryRun)
                }

                "fog_light_front" -> {
                    val on = resolveSwitchOn(action.params)
                    sendIntOrDry(action, SIG_FOG_LIGHT_STATE, AREA_GLOBAL, if (on) VAL_ACTIVE else VAL_OFF, "前雾灯(${if (on) "开" else "关"})", dryRun)
                }

                "hvac_power" -> {
                    val on = resolveSwitchOn(action.params)
                    sendIntOrDry(action, SIG_HVAC_POWER_ON, AREA_GLOBAL, if (on) VAL_ACTIVE else VAL_OFF, "空调电源(${if (on) "开" else "关"})", dryRun)
                }

                "hvac_ac" -> {
                    val on = resolveSwitchOn(action.params)
                    sendIntOrDry(action, SIG_HVAC_AC_ON, AREA_GLOBAL, if (on) VAL_ACTIVE else VAL_OFF, "AC制冷(${if (on) "开" else "关"})", dryRun)
                }

                "hvac_auto" -> {
                    val on = resolveSwitchOn(action.params)
                    sendIntOrDry(action, SIG_HVAC_AUTO_ON, AREA_GLOBAL, if (on) VAL_ACTIVE else VAL_OFF, "自动空调AUTO(${if (on) "开" else "关"})", dryRun)
                }

                "hvac_recirc" -> {
                    val mode = action.params["mode"]?.toString()?.lowercase()
                    val inner = when {
                        mode == "outer" || mode == "fresh" -> false
                        mode == "inner" || mode == "recirc" -> true
                        else -> action.params["on"] != false
                    }
                    // Verified from virtual_data.xml: 1=inner recirc, 2=outer fresh
                    sendIntOrDry(action, SIG_HVAC_RECIRC_MODE, AREA_GLOBAL, if (inner) 1 else 2, "空调${if (inner) "内循环" else "外循环"}", dryRun)
                }

                "hvac_fan_dir" -> {
                    val dir = action.params["dir"]?.toString()?.lowercase()
                        ?: action.params["mode"]?.toString()?.lowercase() ?: "face"
                    val (code, label) = when (dir) {
                        "face_foot" -> 2 to "吹面+吹脚"
                        "foot" -> 3 to "吹脚"
                        "foot_defrost" -> 4 to "吹脚+除霜"
                        "defrost", "window" -> 5 to "吹前窗"
                        else -> 1 to "吹面"
                    }
                    sendIntOrDry(action, SIG_HVAC_FAN_DIR, AREA_GLOBAL, code, "出风模式($label)", dryRun)
                }

                "hvac_dual" -> {
                    val on = resolveSwitchOn(action.params)
                    sendIntOrDry(action, SIG_HVAC_DUAL_STATE, AREA_GLOBAL, if (on) VAL_ACTIVE else VAL_OFF, "温区同步(${if (on) "开" else "关"})", dryRun)
                }

                "hvac_ion" -> {
                    val on = resolveSwitchOn(action.params)
                    sendIntOrDry(action, SIG_HVAC_ION_GEN, AREA_GLOBAL, if (on) VAL_ACTIVE else VAL_OFF, "负离子净化(${if (on) "开" else "关"})", dryRun)
                }

                "hvac_temp" -> {
                    val tempC = ((action.params["tempC"] as? Number)?.toFloat() ?: 24.0f).coerceIn(18.0f, 32.0f)
                    val zone = action.params["zone"]?.toString()?.lowercase() ?: "all"
                    val areas = when (zone) {
                        "driver" -> listOf(AREA_DRIVER)
                        "passenger" -> listOf(AREA_PASSENGER)
                        else -> listOf(AREA_DRIVER, AREA_PASSENGER)
                    }
                    if (!dryRun) {
                        transport.sendInt(SIG_HVAC_POWER_ON, AREA_GLOBAL, VAL_ACTIVE)
                        areas.forEach { transport.sendFloat(SIG_HVAC_TEMP_SET, it, tempC) }
                    }
                    val prefix = if (dryRun) "[演练] " else ""
                    ActionExecutionResult(action, true, dryRun, "${prefix}空调温度($zone)=${tempC}℃")
                }

                "hvac_fan" -> {
                    val level = ((action.params["level"] as? Number)?.toInt() ?: 3).coerceIn(1, 8)
                    sendIntOrDry(action, SIG_HVAC_FAN_SPEED, AREA_GLOBAL, level, "空调风速(${level}档)", dryRun)
                }

                // Verified from OEM /system/etc/virtual_car_config/func/virtual_data.xml:
                // 0x15400515 / 0x15400516: 1=OFF, 2/3/4=VENT(1/2/3), 5/6/7=HEAT(1/2/3)!
                "seat_heat" -> {
                    val isPassenger = action.params["seat"]?.toString() == "passenger"
                    val level = ((action.params["level"] as? Number)?.toInt() ?: 1).coerceIn(0, 3)
                    val code = if (level == 0) 1 else (level + 4)
                    val sig = if (isPassenger) SIG_SEAT_PASSENGER_CLIMATE else SIG_SEAT_DRIVER_CLIMATE
                    sendIntOrDry(action, sig, AREA_GLOBAL, code, "${if (isPassenger) "副驾" else "主驾"}座椅加热(${level}档)", dryRun)
                }

                "seat_vent" -> {
                    val isPassenger = action.params["seat"]?.toString() == "passenger"
                    val level = ((action.params["level"] as? Number)?.toInt() ?: 1).coerceIn(0, 3)
                    val code = if (level == 0) 1 else (level + 1)
                    val sig = if (isPassenger) SIG_SEAT_PASSENGER_CLIMATE else SIG_SEAT_DRIVER_CLIMATE
                    sendIntOrDry(action, sig, AREA_GLOBAL, code, "${if (isPassenger) "副驾" else "主驾"}座椅通风(${level}档)", dryRun)
                }

                "seat_massage" -> {
                    val isPassenger = action.params["seat"]?.toString() == "passenger"
                    val on = resolveSwitchOn(action.params)
                    val sig = if (isPassenger) SIG_SEAT_PASSENGER_MASSAGE else SIG_SEAT_DRIVER_MASSAGE
                    sendIntOrDry(action, sig, AREA_GLOBAL, if (on) VAL_ACTIVE else VAL_OFF, "${if (isPassenger) "副驾" else "主驾"}座椅按摩(${if (on) "开" else "关"})", dryRun)
                }

                "steering_heat" -> {
                    val level = ((action.params["level"] as? Number)?.toInt() ?: 1).coerceIn(0, 2)
                    val code = level + 1
                    sendIntOrDry(action, SIG_STEERING_HEAT, AREA_GLOBAL, code, "方向盘加热(${level}档)", dryRun)
                }

                "window" -> {
                    val act = action.params["action"]?.toString()?.lowercase() ?: "vent"
                    val areaStr = action.params["area"]?.toString()?.lowercase() ?: "all"
                    val valCode = when (act) {
                        "close" -> 5
                        "open" -> 3
                        else -> 1
                    }
                    val areas = when (areaStr) {
                        "fl" -> listOf(16)
                        "fr" -> listOf(64)
                        "rl" -> listOf(256)
                        "rr" -> listOf(1024)
                        else -> WINDOW_AREAS
                    }
                    if (!dryRun) {
                        areas.forEach { transport.sendInt(SIG_WINDOW_POS, it, valCode) }
                    }
                    val prefix = if (dryRun) "[演练] " else ""
                    ActionExecutionResult(action, true, dryRun, "${prefix}车窗($areaStr/$act)")
                }

                "sunroof" -> {
                    val act = action.params["action"]?.toString()?.lowercase() ?: "tilt"
                    val code = when (act) {
                        "close" -> 1
                        "open" -> 11
                        else -> 12
                    }
                    sendIntOrDry(action, SIG_SUNROOF_POS, AREA_GLOBAL, code, "天窗($act)", dryRun)
                }

                "sunshade" -> {
                    val act = action.params["action"]?.toString()?.lowercase() ?: "open"
                    val code = when (act) {
                        "open" -> 1
                        "half" -> 3
                        else -> 2
                    }
                    sendIntOrDry(action, SIG_SUNSHADE_POS, AREA_GLOBAL, code, "遮阳帘($act)", dryRun)
                }

                "tailgate" -> {
                    blockIfNonPark(action, "控制电动尾门", dryRun)?.let { return it }
                    val act = action.params["action"]?.toString()?.lowercase() ?: "open"
                    val open = act != "close"
                    sendIntOrDry(action, SIG_TAILGATE_POS, AREA_GLOBAL, if (open) 100 else 0, "电动尾门(${if (open) "打开" else "关闭"})", dryRun)
                }

                "mirror_fold" -> {
                    val fold = resolveSwitchOn(action.params, primaryKey = "fold")
                    sendIntOrDry(action, SIG_MIRROR_FOLD, AREA_GLOBAL, if (fold) 2 else 1, "外后视镜(${if (fold) "折叠" else "展开"})", dryRun)
                }

                "door_lock" -> {
                    val lock = resolveSwitchOn(action.params, primaryKey = "lock")
                    if (!lock) blockIfNonPark(action, "语音解锁车门", dryRun)?.let { return it }
                    sendIntOrDry(action, SIG_DOOR_LOCK_REQ, AREA_GLOBAL, if (lock) 1 else 2, "中控锁(${if (lock) "落锁" else "解锁"})", dryRun)
                }

                "dome_light" -> {
                    val on = resolveSwitchOn(action.params)
                    sendIntOrDry(action, SIG_DOME_LIGHT, AREA_GLOBAL, if (on) VAL_ACTIVE else VAL_OFF, "车内顶灯(${if (on) "开" else "关"})", dryRun)
                }

                "ambient_light" -> {
                    val on = resolveSwitchOn(action.params)
                    sendIntOrDry(action, SIG_ATMO_LIGHT_ON, AREA_GLOBAL, if (on) VAL_ACTIVE else VAL_OFF, "车内氛围灯(${if (on) "开" else "关"})", dryRun)
                }

                "headlight_hma" -> {
                    val on = resolveSwitchOn(action.params)
                    sendIntOrDry(action, SIG_HEADLIGHT_HMA, AREA_GLOBAL, if (on) VAL_ACTIVE else VAL_OFF, "智能远光灯(${if (on) "开" else "关"})", dryRun)
                }

                "wireless_charge" -> {
                    val on = resolveSwitchOn(action.params)
                    sendIntOrDry(action, SIG_WIRELESS_CHARGE, AREA_GLOBAL, if (on) VAL_ACTIVE else VAL_OFF, "手机无线充电(${if (on) "开" else "关"})", dryRun)
                }

                "screen_brightness" -> {
                    val level = ((action.params["level"] as? Number)?.toInt() ?: 70).coerceIn(10, 100)
                    sendIntOrDry(action, SIG_DISPLAY_BRIGHTNESS, AREA_GLOBAL, level, "中控屏亮度($level%)", dryRun)
                }

                "off_screen" -> {
                    sendIntOrDry(action, SIG_OFF_SCREEN, AREA_GLOBAL, 1, "一键息屏", dryRun)
                }

                "avm_360" -> {
                    val on = resolveSwitchOn(action.params)
                    sendIntOrDry(action, SIG_AVM_REQUEST, AREA_GLOBAL, if (on) 1 else 0, "360°全景影像(${if (on) "开" else "关"})", dryRun)
                }

                "dvr_snap" -> {
                    sendIntOrDry(action, SIG_DVR_SNAP, AREA_GLOBAL, VAL_ACTIVE, "行车记录仪抓拍", dryRun)
                }

                "drive_mode" -> {
                    val mode = action.params["mode"]?.toString()?.lowercase() ?: "comfort"
                    val (code, label) = when (mode) {
                        "eco" -> 0 to "经济模式"
                        "sport" -> 2 to "运动模式"
                        "snow" -> 3 to "雪地模式"
                        "custom" -> 4 to "自定义模式"
                        else -> 1 to "舒适模式"
                    }
                    sendIntOrDry(action, SIG_DRIVE_MODE, AREA_GLOBAL, code, "驾驶模式($label)", dryRun)
                }

                "auto_hold" -> {
                    val on = resolveSwitchOn(action.params)
                    sendIntOrDry(action, SIG_AUTO_HOLD, AREA_GLOBAL, if (on) VAL_ACTIVE else VAL_OFF, "自动驻车AutoHold(${if (on) "开" else "关"})", dryRun)
                }

                "sentinel_mode" -> {
                    val on = resolveSwitchOn(action.params)
                    sendIntOrDry(action, SIG_SENTINEL_SETTING, AREA_GLOBAL, if (on) VAL_ACTIVE else VAL_OFF, "哨兵模式(${if (on) "开" else "关"})", dryRun)
                }

                "car_wash_mode" -> {
                    val on = resolveSwitchOn(action.params)
                    if (on) blockIfNonPark(action, "开启洗车模式", dryRun)?.let { return it }
                    sendIntOrDry(action, SIG_CAR_WASH_MODE, AREA_GLOBAL, if (on) VAL_ACTIVE else VAL_OFF, "洗车模式(${if (on) "开" else "关"})", dryRun)
                }

                "camping_mode" -> {
                    val on = resolveSwitchOn(action.params)
                    if (on) blockIfNonPark(action, "开启露营模式", dryRun)?.let { return it }
                    sendIntOrDry(action, SIG_CAMPING_MODE, AREA_GLOBAL, if (on) VAL_ACTIVE else VAL_OFF, "露营模式(${if (on) "开" else "关"})", dryRun)
                }

                "pet_mode" -> {
                    val on = resolveSwitchOn(action.params)
                    if (on) blockIfNonPark(action, "开启宠物模式", dryRun)?.let { return it }
                    sendIntOrDry(action, SIG_PET_MODE, AREA_GLOBAL, if (on) VAL_ACTIVE else VAL_OFF, "宠物模式(${if (on) "开" else "关"})", dryRun)
                }

                "read_state" -> readState(action, dryRun)

                else -> ActionExecutionResult(action, false, dryRun, "未映射的动作类型: ${action.type}")
            }
        }.getOrElse { err ->
            ActionExecutionResult(action, false, dryRun, "执行异常(${action.type}): ${err.message}")
        }
    }

    private fun readState(action: VoiceAction, dryRun: Boolean): ActionExecutionResult {
        val sunroof = capabilitiesProvider().sunroof
        if (dryRun) {
            val sample = "[演练示例] P挡 · 电量 78.5% · 续航 312km · 车内 24.0℃ · 车外 18.0℃ · " +
                "空调开启 · 主驾设定 23.0℃ · 副驾设定 24.0℃ · 风速 3 档" + if (sunroof) " · 天窗关闭" else ""
            return ActionExecutionResult(action, true, true, sample)
        }
        fun int(signal: Int) = runCatching { transport.getInt(signal, AREA_GLOBAL) }.getOrNull()
        fun float(signal: Int, area: Int, range: ClosedFloatingPointRange<Float>) =
            runCatching { transport.getFloat(signal, area) }.getOrNull()?.takeIf { it in range }
        val fields = buildList {
            when (int(SIG_GEAR)) {
                GEAR_D -> add("D挡")
                GEAR_R -> add("R挡")
                GEAR_N -> add("N挡")
                GEAR_P -> add("P挡")
            }
            float(SIG_EV_BATTERY_SOC, AREA_GLOBAL, 0f..100f)?.let { add(String.format(Locale.ROOT, "电量 %.1f%%", it)) }
            int(SIG_RANGE_KM)?.takeIf { it in 0..2000 }?.let { add("续航 ${it}km") }
            float(SIG_HVAC_IN_OUT_TEMP, AREA_TEMP_IN, -60f..100f)?.let { add("车内 $it℃") }
            float(SIG_HVAC_IN_OUT_TEMP, AREA_TEMP_OUT, -60f..100f)?.let { add("车外 $it℃") }
            when (int(SIG_HVAC_POWER_ON)) {
                VAL_OFF -> add("空调关闭")
                VAL_ACTIVE -> add("空调开启")
            }
            float(SIG_HVAC_TEMP_SET, AREA_DRIVER, 16f..33f)?.let { add("主驾设定 $it℃") }
            float(SIG_HVAC_TEMP_SET, AREA_PASSENGER, 16f..33f)?.let { add("副驾设定 $it℃") }
            int(SIG_HVAC_FAN_SPEED)?.takeIf { it in 1..8 }?.let { add("风速 $it 档") }
            if (sunroof) when (int(SIG_SUNROOF_POS)) {
                1 -> add("天窗关闭")
                11 -> add("天窗开启")
                12 -> add("天窗翘起")
            }
        }
        return ActionExecutionResult(action, fields.isNotEmpty(), false, fields.joinToString(" · ").ifBlank { "未读到有效车况" })
    }

    private fun blockIfNonPark(action: VoiceAction, label: String, dryRun: Boolean): ActionExecutionResult? {
        if (!safetyGuardProvider() || dryRun) return null
        val gear = runCatching { transport.getInt(SIG_GEAR, AREA_GLOBAL) }.getOrNull()
        if (gear != null && gear in NON_PARK_GEARS) {
            return ActionExecutionResult(
                action = action,
                ok = false,
                dryRun = false,
                message = "行车安全护栏：当前非 P 挡，已拦截$label",
            )
        }
        return null
    }

    private fun sendIntOrDry(
        action: VoiceAction,
        signalId: Int,
        area: Int,
        value: Int,
        label: String,
        dryRun: Boolean,
    ): ActionExecutionResult {
        if (!dryRun) {
            transport.sendInt(signalId, area, value)
        }
        val prefix = if (dryRun) "[演练] " else ""
        return ActionExecutionResult(
            action = action,
            ok = true,
            dryRun = dryRun,
            message = "$prefix$label [sig=$signalId,area=$area,val=$value]",
        )
    }
}
