package com.icar03.localvoice.model

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * A user-defined multi-action shortcut / scene macro (e.g., "下雨模式", "暖车模式").
 * Can be executed with 1 tap on the screen OR via voice through Xiaozhi MCP `self.car.run_scene`.
 */
data class VoiceShortcut(
    val id: String = UUID.randomUUID().toString().take(8),
    val name: String,
    val triggers: List<String> = emptyList(),
    val actions: List<VoiceAction> = emptyList(),
)

/**
 * Reusable preset catalog of selectable actions for the visual Shortcut Builder dialog.
 */
data class ShortcutActionOption(
    val key: String,
    val label: String,
    val action: VoiceAction,
) {
    companion object {
        val ALL_OPTIONS: List<ShortcutActionOption> = listOf(
            ShortcutActionOption("wiper_front_auto", "前雨刮 · 自动", VoiceAction("wiper_front", mapOf("mode" to "auto"))),
            ShortcutActionOption("wiper_front_low", "前雨刮 · 低速", VoiceAction("wiper_front", mapOf("mode" to "low"))),
            ShortcutActionOption("wiper_front_off", "前雨刮 · 关闭", VoiceAction("wiper_front", mapOf("mode" to "off"))),
            ShortcutActionOption("wiper_rear_on", "后雨刮 · 开启", VoiceAction("wiper_rear", mapOf("on" to true))),
            ShortcutActionOption("wiper_rear_off", "后雨刮 · 关闭", VoiceAction("wiper_rear", mapOf("on" to false))),
            ShortcutActionOption("mirror_heat_on", "后视镜加热/后除霜 · 开启", VoiceAction("mirror_heat", mapOf("on" to true))),
            ShortcutActionOption("defrost_front_on", "前挡除霜 · 开启", VoiceAction("defrost_front", mapOf("on" to true))),
            ShortcutActionOption("front_wind_heat_on", "前风挡电加热 · 开启", VoiceAction("front_wind_heat", mapOf("on" to true))),
            ShortcutActionOption("fog_light_rear_on", "后雾灯 · 开启", VoiceAction("fog_light_rear", mapOf("on" to true))),
            ShortcutActionOption("fog_light_rear_off", "后雾灯 · 关闭", VoiceAction("fog_light_rear", mapOf("on" to false))),
            ShortcutActionOption("fog_light_front_on", "前雾灯 · 开启", VoiceAction("fog_light_front", mapOf("on" to true))),
            ShortcutActionOption("hvac_temp_26", "空调制暖 · 26℃", VoiceAction("hvac_temp", mapOf("tempC" to 26.0, "zone" to "all"))),
            ShortcutActionOption("hvac_temp_24", "空调舒适 · 24℃", VoiceAction("hvac_temp", mapOf("tempC" to 24.0, "zone" to "all"))),
            ShortcutActionOption("hvac_temp_21", "空调制冷 · 21℃", VoiceAction("hvac_temp", mapOf("tempC" to 21.0, "zone" to "all"))),
            ShortcutActionOption("hvac_auto_on", "自动空调 AUTO · 开启", VoiceAction("hvac_auto", mapOf("on" to true))),
            ShortcutActionOption("hvac_recirc_inner", "空调内循环（防尾气）", VoiceAction("hvac_recirc", mapOf("mode" to "inner"))),
            ShortcutActionOption("hvac_recirc_outer", "空调外循环（换新风）", VoiceAction("hvac_recirc", mapOf("mode" to "outer"))),
            ShortcutActionOption("hvac_ion_on", "负离子净化 · 开启", VoiceAction("hvac_ion", mapOf("on" to true))),
            ShortcutActionOption("hvac_fan_3", "空调风速 · 3档", VoiceAction("hvac_fan", mapOf("level" to 3))),
            ShortcutActionOption("hvac_fan_5", "空调风速 · 5档", VoiceAction("hvac_fan", mapOf("level" to 5))),
            ShortcutActionOption("hvac_power_off", "关闭空调", VoiceAction("hvac_power", mapOf("on" to false))),
            ShortcutActionOption("seat_heat_driver_2", "主驾座椅加热 · 2档", VoiceAction("seat_heat", mapOf("seat" to "driver", "level" to 2))),
            ShortcutActionOption("seat_heat_passenger_2", "副驾座椅加热 · 2档", VoiceAction("seat_heat", mapOf("seat" to "passenger", "level" to 2))),
            ShortcutActionOption("seat_vent_driver_2", "主驾座椅通风 · 2档", VoiceAction("seat_vent", mapOf("seat" to "driver", "level" to 2))),
            ShortcutActionOption("seat_massage_driver_on", "主驾座椅按摩 · 开启", VoiceAction("seat_massage", mapOf("seat" to "driver", "on" to true))),
            ShortcutActionOption("steering_heat_1", "方向盘加热 · 1档", VoiceAction("steering_heat", mapOf("level" to 1))),
            ShortcutActionOption("window_vent", "四门车窗 · 留缝透气", VoiceAction("window", mapOf("area" to "all", "action" to "vent"))),
            ShortcutActionOption("window_close", "四门车窗 · 全部关闭", VoiceAction("window", mapOf("area" to "all", "action" to "close"))),
            ShortcutActionOption("sunroof_tilt", "电动天窗 · 翘起透气（需二次确认）", VoiceAction("sunroof", mapOf("action" to "tilt"))),
            ShortcutActionOption("sunroof_close", "电动天窗 · 关闭（需二次确认）", VoiceAction("sunroof", mapOf("action" to "close"))),
            ShortcutActionOption("sunshade_open", "电动遮阳帘 · 打开", VoiceAction("sunshade", mapOf("action" to "open"))),
            ShortcutActionOption("sunshade_close", "电动遮阳帘 · 关闭", VoiceAction("sunshade", mapOf("action" to "close"))),
            ShortcutActionOption("tailgate_open", "电动尾门 · 打开（需二次确认）", VoiceAction("tailgate", mapOf("action" to "open"))),
            ShortcutActionOption("mirror_fold_on", "外后视镜 · 折叠", VoiceAction("mirror_fold", mapOf("fold" to true))),
            ShortcutActionOption("mirror_fold_off", "外后视镜 · 展开", VoiceAction("mirror_fold", mapOf("fold" to false))),
            ShortcutActionOption("door_lock_on", "中控车门 · 落锁", VoiceAction("door_lock", mapOf("lock" to true))),
            ShortcutActionOption("dome_light_on", "车内顶灯 · 开启", VoiceAction("dome_light", mapOf("on" to true))),
            ShortcutActionOption("ambient_light_on", "车内氛围灯 · 开启", VoiceAction("ambient_light", mapOf("on" to true))),
            ShortcutActionOption("wireless_charge_off", "手机无线充电 · 关闭", VoiceAction("wireless_charge", mapOf("on" to false))),
            ShortcutActionOption("avm_360_on", "360° 全景影像 · 打开", VoiceAction("avm_360", mapOf("on" to true))),
            ShortcutActionOption("dvr_snap", "行车记录仪 · 一键抓拍", VoiceAction("dvr_snap")),
            ShortcutActionOption("sentinel_on", "哨兵模式 · 开启", VoiceAction("sentinel_mode", mapOf("on" to true))),
            ShortcutActionOption("car_wash_on", "洗车模式 · 开启（需二次确认）", VoiceAction("car_wash_mode", mapOf("on" to true))),
            ShortcutActionOption("camping_on", "露营模式 · 开启（需二次确认）", VoiceAction("camping_mode", mapOf("on" to true))),
            ShortcutActionOption("off_screen", "中控屏 · 一键息屏", VoiceAction("off_screen")),
        )

        // Android JSON may read a whole-valued temperature back as an Int.
        private fun VoiceAction.sameAs(other: VoiceAction): Boolean =
            type == other.type && params.keys == other.params.keys && params.all { (key, value) ->
                val target = other.params[key]
                if (value is Number && target is Number) value.toDouble() == target.toDouble() else value == target
            }

        fun availableToAdd(current: List<VoiceAction>, caps: VehicleCapabilities): List<VoiceAction> =
            ALL_OPTIONS.map { it.action }.filter { candidate ->
                caps.isActionSupported(candidate).first && current.none { candidate.sameAs(it) }
            }

        fun describeAction(action: VoiceAction): String {
            val matched = ALL_OPTIONS.firstOrNull { it.action.sameAs(action) }
            if (matched != null) return matched.label
            return when (action.type) {
                "wiper_front" -> "前雨刮(${action.params["mode"] ?: "auto"})"
                "wiper_rear" -> "后雨刮(${if (action.params["on"] != false) "开" else "关"})"
                "mirror_heat", "defrost_rear" -> "后视镜加热(${if (action.params["on"] != false) "开" else "关"})"
                "defrost_front" -> "前挡除霜(${if (action.params["on"] != false) "开" else "关"})"
                "front_wind_heat" -> "前风挡加热(${if (action.params["on"] != false) "开" else "关"})"
                "fog_light_rear" -> "后雾灯(${if (action.params["on"] != false) "开" else "关"})"
                "fog_light_front" -> "前雾灯(${if (action.params["on"] != false) "开" else "关"})"
                "hvac_temp" -> "空调 ${action.params["tempC"] ?: 24}℃"
                "hvac_fan" -> "风速 ${action.params["level"] ?: 3}档"
                "hvac_power" -> if (action.params["on"] != false) "开启空调" else "关闭空调"
                "hvac_auto" -> "自动空调(${if (action.params["on"] != false) "开" else "关"})"
                "hvac_recirc" -> if (action.params["mode"] == "outer") "空调外循环" else "空调内循环"
                "hvac_fan_dir" -> "出风模式(${action.params["dir"] ?: "face"})"
                "hvac_dual" -> "温区同步(${if (action.params["on"] != false) "开" else "关"})"
                "hvac_ion" -> "负离子净化(${if (action.params["on"] != false) "开" else "关"})"
                "seat_heat" -> "${if (action.params["seat"] == "passenger") "副驾" else "主驾"}座椅加热(${action.params["level"] ?: 2}档)"
                "seat_vent" -> "${if (action.params["seat"] == "passenger") "副驾" else "主驾"}座椅通风(${action.params["level"] ?: 2}档)"
                "seat_massage" -> "${if (action.params["seat"] == "passenger") "副驾" else "主驾"}座椅按摩(${if (action.params["on"] != false) "开" else "关"})"
                "steering_heat" -> "方向盘加热(${action.params["level"] ?: 1}档)"
                "window" -> "车窗(${action.params["action"] ?: "vent"})"
                "sunroof" -> "天窗(${action.params["action"] ?: "tilt"})"
                "sunshade" -> "遮阳帘(${action.params["action"] ?: "open"})"
                "tailgate" -> "电动尾门(${if (action.params["action"] == "close") "关" else "开"})"
                "mirror_fold" -> if (action.params["fold"] != false) "折叠后视镜" else "展开后视镜"
                "door_lock" -> if (action.params["lock"] != false) "车门落锁" else "车门解锁"
                "dome_light" -> "车内顶灯(${if (action.params["on"] != false) "开" else "关"})"
                "ambient_light" -> "氛围灯(${if (action.params["on"] != false) "开" else "关"})"
                "headlight_hma" -> "智能远光(${if (action.params["on"] != false) "开" else "关"})"
                "wireless_charge" -> "无线充电(${if (action.params["on"] != false) "开" else "关"})"
                "screen_brightness" -> "屏幕亮度(${action.params["level"] ?: 70}%)"
                "off_screen" -> "一键息屏"
                "avm_360" -> "360全景影像(${if (action.params["on"] != false) "开" else "关"})"
                "dvr_snap" -> "记录仪抓拍"
                "drive_mode" -> "驾驶模式(${action.params["mode"] ?: "comfort"})"
                "auto_hold" -> "自动驻车(${if (action.params["on"] != false) "开" else "关"})"
                "sentinel_mode" -> "哨兵模式(${if (action.params["on"] != false) "开" else "关"})"
                "car_wash_mode" -> "洗车模式(${if (action.params["on"] != false) "开" else "关"})"
                "camping_mode" -> "露营模式(${if (action.params["on"] != false) "开" else "关"})"
                "pet_mode" -> "宠物模式(${if (action.params["on"] != false) "开" else "关"})"
                else -> action.type
            }
        }
    }
}

class ShortcutManager(initial: List<VoiceShortcut> = defaultShortcuts()) {

    private val shortcuts = mutableListOf<VoiceShortcut>().apply { addAll(initial) }

    @Synchronized
    fun getAll(): List<VoiceShortcut> = shortcuts.toList()

    @Synchronized
    fun setAll(items: List<VoiceShortcut>) {
        shortcuts.clear()
        shortcuts.addAll(items)
    }

    @Synchronized
    fun match(query: String): VoiceShortcut? {
        val norm = normalize(query)
        if (norm.isEmpty()) return null

        // 1. Exact match on name or trigger
        shortcuts.firstOrNull { sc ->
            normalize(sc.name) == norm || sc.triggers.any { normalize(it) == norm }
        }?.let { return it }

        // 2. Contains match (e.g. "帮我开启下雨模式" contains "下雨模式", or "外面下雨了" contains "下雨了")
        return shortcuts.firstOrNull { sc ->
            val nName = normalize(sc.name)
            (nName.length >= 2 && (norm.contains(nName) || nName.contains(norm))) ||
                sc.triggers.any { t ->
                    val nt = normalize(t)
                    nt.length >= 2 && (norm.contains(nt) || nt.contains(norm))
                }
        }
    }

    companion object {
        private fun normalize(s: String): String =
            s.lowercase().replace(Regex("[\\s，。！？、,.!?~～的了吧啊呢模式打开开启启动执行]"), "")

        fun defaultShortcuts(): List<VoiceShortcut> = listOf(
            VoiceShortcut(
                id = "rain_mode",
                name = "下雨模式",
                triggers = listOf("下雨了", "雨天模式", "暴雨模式"),
                actions = listOf(
                    VoiceAction("wiper_front", mapOf("mode" to "auto")),
                    VoiceAction("wiper_rear", mapOf("on" to true)),
                    VoiceAction("mirror_heat", mapOf("on" to true)),
                    VoiceAction("defrost_front", mapOf("on" to true)),
                    VoiceAction("fog_light_rear", mapOf("on" to true)),
                ),
            ),
            VoiceShortcut(
                id = "warm_up",
                name = "暖车模式",
                triggers = listOf("有点冷", "太冷了", "暖车"),
                actions = listOf(
                    VoiceAction("hvac_temp", mapOf("tempC" to 26.0, "zone" to "all")),
                    VoiceAction("hvac_fan", mapOf("level" to 3)),
                ),
            ),
            VoiceShortcut(
                id = "fresh_air",
                name = "快速透气",
                triggers = listOf("透透气", "换换气", "车里太闷"),
                actions = listOf(
                    VoiceAction("window", mapOf("area" to "all", "action" to "vent")),
                    VoiceAction("hvac_fan", mapOf("level" to 4)),
                ),
            ),
        )

        fun toJson(list: List<VoiceShortcut>): String {
            val arr = JSONArray()
            list.forEach { sc ->
                val obj = JSONObject()
                obj.put("id", sc.id)
                obj.put("name", sc.name)
                obj.put("triggers", JSONArray(sc.triggers))
                val actArr = JSONArray()
                sc.actions.forEach { act ->
                    val aObj = JSONObject()
                    aObj.put("type", act.type)
                    val pObj = JSONObject()
                    act.params.forEach { (k, v) -> pObj.put(k, v) }
                    aObj.put("params", pObj)
                    actArr.put(aObj)
                }
                obj.put("actions", actArr)
                arr.put(obj)
            }
            return arr.toString(2)
        }

        fun fromJson(raw: String): List<VoiceShortcut> {
            val arr = JSONArray(raw)
            return buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val name = obj.optString("name", "").trim()
                    if (name.isEmpty()) continue
                    val id = obj.optString("id", "").ifBlank { UUID.randomUUID().toString().take(8) }
                    val triggers = mutableListOf<String>()
                    val tArr = obj.optJSONArray("triggers")
                    if (tArr != null) {
                        for (j in 0 until tArr.length()) {
                            val t = tArr.optString(j, "").trim()
                            if (t.isNotEmpty()) triggers.add(t)
                        }
                    }
                    val actions = mutableListOf<VoiceAction>()
                    val aArr = obj.optJSONArray("actions")
                    if (aArr != null) {
                        for (j in 0 until aArr.length()) {
                            val aObj = aArr.optJSONObject(j) ?: continue
                            val type = aObj.optString("type", "").trim()
                            if (type.isEmpty()) continue
                            val map = linkedMapOf<String, Any?>()
                            val pObj = aObj.optJSONObject("params")
                            if (pObj != null) {
                                val ks = pObj.keys()
                                while (ks.hasNext()) {
                                    val k = ks.next()
                                    map[k] = pObj.opt(k)
                                }
                            }
                            actions.add(VoiceAction(type, map))
                        }
                    }
                    add(VoiceShortcut(id = id, name = name, triggers = triggers, actions = actions))
                }
            }
        }
    }
}
