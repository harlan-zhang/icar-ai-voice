package com.icar03.localvoice.nlu

import com.icar03.localvoice.model.LlmGenResult
import com.icar03.localvoice.model.ParseResult
import com.icar03.localvoice.model.VoiceAction
import org.json.JSONArray
import org.json.JSONObject

/**
 * Parses structured JSON output from the local LLM, applies offline POI fuzzy correction,
 * and also offers a fast deterministic multi-clause fallback parser for benchmarking or
 * when no GGUF model is loaded yet.
 */
object VoiceActionParser {

    private val THINK_BLOCK_REGEX = Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE)
    private val CLAUSE_SPLIT_REGEX = Regex("[,，、。；;!！?？\\n]+|并且|还有|然后|顺便|同时|以及|再帮我|再把|再")
    private val TEMP_REGEX = Regex("(\\d{2}(?:\\.5)?)\\s*(?:度|℃|摄氏度)")
    private val FAN_REGEX = Regex("风(?:速|量|挡|档).*?([1-8一二三四五六七八])|([1-8一二三四五六七八])\\s*[档挡]风")
    private val LEVEL_REGEX = Regex("([0-3零一二三两])\\s*[档挡级]")
    private val NAV_REGEX = Regex("(?:帮我|请|我要|我想)?(?:导航(?:到|去)?|带我(?:去|到)|开车(?:去|到)|去一下)(.+)")

    fun parseLlmOutput(
        raw: String,
        poiMatcher: PoiMatcher,
        metrics: LlmGenResult? = null,
    ): ParseResult? {
        val cleaned = THINK_BLOCK_REGEX.replace(raw, "").trim()
        val jsonStr = extractFirstJsonObject(cleaned) ?: return null
        return runCatching {
            val obj = JSONObject(jsonStr)
            val actionsArr = obj.optJSONArray("actions") ?: JSONArray()
            val actions = mutableListOf<VoiceAction>()
            for (i in 0 until actionsArr.length()) {
                val item = actionsArr.optJSONObject(i) ?: continue
                val type = item.optString("type", "").trim()
                if (type.isEmpty()) continue
                val paramsObj = item.optJSONObject("params")
                val params = linkedMapOf<String, Any?>()
                if (paramsObj != null) {
                    val keys = paramsObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        params[k] = paramsObj.opt(k)
                    }
                }
                actions.add(postProcessAction(VoiceAction(type, params), poiMatcher))
            }
            val reply = obj.optString("reply", "").ifBlank { summarizeActions(actions) }
            ParseResult(
                actions = actions,
                reply = reply,
                engine = "local_llm",
                rawOutput = raw,
                llmMetrics = metrics,
            )
        }.getOrNull()
    }

    fun parseWithRules(utterance: String, poiMatcher: PoiMatcher): ParseResult {
        val trimmed = utterance.trim()
        if (trimmed.isEmpty()) {
            return ParseResult(emptyList(), "没有听清，请再说一次", engine = "rule_fallback")
        }

        val actions = mutableListOf<VoiceAction>()
        val clauses = splitClauses(trimmed)

        for (clause in clauses) {
            if (clause.isBlank()) continue
            val beforeCount = actions.size
            extractActionsFromClause(clause, poiMatcher, actions)
            // If clause contains "和"/"跟" separating multiple device commands (e.g. "打开雨刮和雾灯")
            if (actions.size == beforeCount && (clause.contains("和") || clause.contains("跟"))) {
                val inheritedVerb = when {
                    clause.contains("关") || clause.contains("停") -> "关闭"
                    clause.contains("开") || clause.contains("启") -> "打开"
                    else -> ""
                }
                clause.split("和", "跟").forEach { sub ->
                    val candidate = if (inheritedVerb.isNotEmpty() && !sub.contains("开") && !sub.contains("关")) {
                        inheritedVerb + sub
                    } else {
                        sub
                    }
                    extractActionsFromClause(candidate, poiMatcher, actions)
                }
            }
        }

        // Deduplicate identical consecutive actions while preserving order
        val deduped = actions.distinct()
        val reply = if (deduped.isNotEmpty()) {
            summarizeActions(deduped)
        } else {
            "本地规则暂未匹配到指令：$trimmed"
        }
        return ParseResult(
            actions = deduped,
            reply = reply,
            engine = "rule_fallback",
            rawOutput = trimmed,
        )
    }

    private fun splitClauses(text: String): List<String> {
        val raw = CLAUSE_SPLIT_REGEX.split(text).map { it.trim() }.filter { it.isNotEmpty() }
        // Further split sentences where "打开/关闭" repeats without punctuation, e.g. "打开雨刮打开雾灯"
        val out = mutableListOf<String>()
        val repeatedVerb = Regex("(?<=.{2})(?=(?:打开|开启|关闭|关掉|导航去|导航到))")
        for (part in raw) {
            repeatedVerb.split(part).map { it.trim() }.filter { it.isNotEmpty() }.forEach { out.add(it) }
        }
        return out
    }

    private fun extractActionsFromClause(
        clause: String,
        poiMatcher: PoiMatcher,
        out: MutableList<VoiceAction>,
    ) {
        val isOff = clause.contains("关闭") || clause.contains("关掉") || clause.contains("关上") ||
            (clause.startsWith("关") && !clause.contains("开")) || clause.contains("停止")

        // 1. Navigation
        val navMatch = NAV_REGEX.find(clause)
        if (navMatch != null) {
            val rawDest = navMatch.groupValues[1].trim()
            if (rawDest.isNotEmpty()) {
                val action = postProcessAction(
                    VoiceAction("navigate", mapOf("destination" to rawDest)),
                    poiMatcher
                )
                out.add(action)
                return
            }
        }

        // 2. Wiper (front / rear)
        if (clause.contains("雨刮") || clause.contains("雨刷")) {
            if (clause.contains("后雨刮") || clause.contains("后雨刷")) {
                out.add(VoiceAction("wiper_rear", mapOf("on" to !isOff)))
            } else {
                val mode = when {
                    isOff -> "off"
                    clause.contains("高速") || clause.contains("快") -> "high"
                    clause.contains("自动") -> "auto"
                    else -> "low"
                }
                out.add(VoiceAction("wiper_front", mapOf("mode" to mode)))
            }
        }

        // 3. Mirror heat & rear/front defroster
        if (clause.contains("后视镜加热") || clause.contains("后挡除霜") || clause.contains("后窗除霜") || clause.contains("后除霜")) {
            out.add(VoiceAction("mirror_heat", mapOf("on" to !isOff)))
        }
        if (clause.contains("前挡除霜") || clause.contains("前窗除霜") || clause.contains("前除霜") || clause.contains("前挡除雾")) {
            out.add(VoiceAction("defrost_front", mapOf("on" to !isOff)))
        }
        if (clause.contains("前风挡加热") || clause.contains("前挡加热")) {
            out.add(VoiceAction("front_wind_heat", mapOf("on" to !isOff)))
        }

        // 4. Fog lights
        if (clause.contains("雾灯")) {
            val frontOnly = clause.contains("前雾灯") && !clause.contains("后雾灯")
            val rearMentioned = clause.contains("后雾灯") || !clause.contains("前雾灯")
            if (frontOnly || clause.contains("前雾灯")) {
                out.add(VoiceAction("fog_light_front", mapOf("on" to !isOff)))
            }
            if (rearMentioned) {
                out.add(VoiceAction("fog_light_rear", mapOf("on" to !isOff)))
            }
        }

        // 5. HVAC temperature / fan / AC / power
        val tempMatch = TEMP_REGEX.find(clause)
        if (tempMatch != null) {
            val temp = tempMatch.groupValues[1].toFloatOrNull()
            if (temp != null) {
                val zone = when {
                    clause.contains("主驾") -> "driver"
                    clause.contains("副驾") -> "passenger"
                    else -> "all"
                }
                out.add(VoiceAction("hvac_temp", mapOf("tempC" to temp.coerceIn(18f, 32f), "zone" to zone)))
            }
        }
        val fanMatch = FAN_REGEX.find(clause)
        if (fanMatch != null) {
            val digitStr = fanMatch.groupValues[1].ifEmpty { fanMatch.groupValues[2] }
            val level = parseChineseDigit(digitStr)?.coerceIn(1, 8)
            if (level != null) {
                out.add(VoiceAction("hvac_fan", mapOf("level" to level)))
            }
        }
        if (clause.contains("制冷") || clause.contains("AC", ignoreCase = true)) {
            out.add(VoiceAction("hvac_ac", mapOf("on" to !isOff)))
        } else if (clause.contains("空调") && tempMatch == null && fanMatch == null) {
            out.add(VoiceAction("hvac_power", mapOf("on" to !isOff)))
        }

        // 6. Seat heat / ventilation & steering wheel heat
        if (clause.contains("座椅加热")) {
            val seat = if (clause.contains("副驾")) "passenger" else "driver"
            val level = if (isOff) 0 else (extractLevel(clause) ?: 1).coerceIn(0, 3)
            out.add(VoiceAction("seat_heat", mapOf("seat" to seat, "level" to level)))
        }
        if (clause.contains("座椅通风")) {
            val seat = if (clause.contains("副驾")) "passenger" else "driver"
            val level = if (isOff) 0 else (extractLevel(clause) ?: 1).coerceIn(0, 3)
            out.add(VoiceAction("seat_vent", mapOf("seat" to seat, "level" to level)))
        }
        if (clause.contains("方向盘加热")) {
            val level = if (isOff) 0 else (extractLevel(clause) ?: 1).coerceIn(0, 2)
            out.add(VoiceAction("steering_heat", mapOf("level" to level)))
        }

        // 7. Windows / Sunroof / Sunshade / Mirror fold / Door lock
        if (clause.contains("车窗") || clause.contains("窗户")) {
            val act = when {
                isOff -> "close"
                clause.contains("透气") || clause.contains("缝") -> "vent"
                else -> "open"
            }
            val area = when {
                clause.contains("主驾") || clause.contains("左前") -> "fl"
                clause.contains("副驾") || clause.contains("右前") -> "fr"
                clause.contains("左后") -> "rl"
                clause.contains("右后") -> "rr"
                else -> "all"
            }
            out.add(VoiceAction("window", mapOf("action" to act, "area" to area)))
        }
        if (clause.contains("天窗")) {
            val act = when {
                isOff -> "close"
                clause.contains("翘") || clause.contains("透气") -> "tilt"
                else -> "open"
            }
            out.add(VoiceAction("sunroof", mapOf("action" to act)))
        }
        if (clause.contains("遮阳帘")) {
            val act = when {
                isOff -> "close"
                clause.contains("半") -> "half"
                else -> "open"
            }
            out.add(VoiceAction("sunshade", mapOf("action" to act)))
        }
        if (clause.contains("后视镜折叠") || clause.contains("折叠后视镜") || clause.contains("展开后视镜")) {
            val fold = !clause.contains("展开") && !isOff
            out.add(VoiceAction("mirror_fold", mapOf("fold" to fold)))
        }
        if (clause.contains("锁车") || clause.contains("落锁")) {
            out.add(VoiceAction("door_lock", mapOf("lock" to true)))
        } else if (clause.contains("解锁车门") || clause.contains("开锁")) {
            out.add(VoiceAction("door_lock", mapOf("lock" to false)))
        }

        // 8. Status query
        if (clause.contains("电量") || clause.contains("续航") || clause.contains("车内温度") || clause.contains("车况")) {
            out.add(VoiceAction("read_state"))
        }
    }

    private fun postProcessAction(action: VoiceAction, poiMatcher: PoiMatcher): VoiceAction {
        if (action.type != "navigate") return action
        val rawDest = action.params["destination"]?.toString()?.trim().orEmpty()
        if (rawDest.isEmpty()) return action
        val match = poiMatcher.match(rawDest)
        if (match != null) {
            val enriched = match.navigationParams(rawDest)
            enriched["matchScore"] = Math.round(match.score * 100.0) / 100.0
            return VoiceAction("navigate", enriched)
        }
        return action
    }

    private fun extractLevel(clause: String): Int? {
        val m = LEVEL_REGEX.find(clause) ?: return null
        return parseChineseDigit(m.groupValues[1])
    }

    private fun parseChineseDigit(s: String): Int? = when (s) {
        "0", "零" -> 0
        "1", "一" -> 1
        "2", "二", "两" -> 2
        "3", "三" -> 3
        "4", "四" -> 4
        "5", "五" -> 5
        "6", "六" -> 6
        "7", "七" -> 7
        "8", "八" -> 8
        else -> s.toIntOrNull()
    }

    fun extractFirstJsonObject(text: String): String? {
        var inString = false
        var escaped = false
        var depth = 0
        var start = -1
        for (i in text.indices) {
            val c = text[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (c == '\\') {
                    escaped = true
                } else if (c == '"') {
                    inString = false
                }
                continue
            }
            when (c) {
                '"' -> inString = true
                '{' -> {
                    if (depth == 0) start = i
                    depth++
                }
                '}' -> {
                    if (depth > 0) {
                        depth--
                        if (depth == 0 && start >= 0) {
                            return text.substring(start, i + 1)
                        }
                    }
                }
            }
        }
        return null
    }

    fun summarizeActions(actions: List<VoiceAction>): String {
        if (actions.isEmpty()) return "没有识别到可执行指令"
        val labels = actions.map { a ->
            when (a.type) {
                "wiper_front" -> if (a.params["mode"] == "off") "关闭前雨刮" else "打开前雨刮"
                "wiper_rear" -> if (a.params["on"] == false) "关闭后雨刮" else "打开后雨刮"
                "mirror_heat" -> if (a.params["on"] == false) "关闭后视镜加热" else "打开后视镜加热"
                "defrost_front" -> if (a.params["on"] == false) "关闭前挡除霜" else "打开前挡除霜"
                "front_wind_heat" -> if (a.params["on"] == false) "关闭前风挡加热" else "打开前风挡加热"
                "fog_light_rear" -> if (a.params["on"] == false) "关闭后雾灯" else "打开后雾灯"
                "fog_light_front" -> if (a.params["on"] == false) "关闭前雾灯" else "打开前雾灯"
                "hvac_power" -> if (a.params["on"] == false) "关闭空调" else "打开空调"
                "hvac_ac" -> if (a.params["on"] == false) "关闭AC制冷" else "打开AC制冷"
                "hvac_temp" -> "空调调到${a.params["tempC"]}度"
                "hvac_fan" -> "风速调到${a.params["level"]}档"
                "seat_heat" -> "座椅加热${a.params["level"]}档"
                "seat_vent" -> "座椅通风${a.params["level"]}档"
                "steering_heat" -> "方向盘加热${a.params["level"]}档"
                "window" -> "控制车窗(${a.params["action"]})"
                "sunroof" -> "控制天窗(${a.params["action"]})"
                "sunshade" -> "控制遮阳帘(${a.params["action"]})"
                "mirror_fold" -> if (a.params["fold"] == true) "折叠后视镜" else "展开后视镜"
                "door_lock" -> if (a.params["lock"] == true) "锁车" else "解锁车门"
                "navigate" -> {
                    val dest = a.params["destination"]?.toString().orEmpty()
                    val corrected = a.params["corrected"] == true
                    if (corrected) "已纠偏并导航去$dest" else "导航去$dest"
                }
                "read_state" -> "查询车况"
                else -> a.type
            }
        }
        return "已处理：${labels.joinToString("、")}"
    }
}
