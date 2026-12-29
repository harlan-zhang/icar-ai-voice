package com.icar03.localvoice.xiaozhi

import com.icar03.localvoice.BuildConfig
import com.icar03.localvoice.car.VoiceVehicleExecutor
import com.icar03.localvoice.car.resolveForNavigation
import com.icar03.localvoice.map.FIX_REQUIRED
import com.icar03.localvoice.map.KEY_REQUIRED
import com.icar03.localvoice.map.PlaceContextProvider
import com.icar03.localvoice.map.SearchServiceException
import com.icar03.localvoice.map.description
import com.icar03.localvoice.map.field
import com.icar03.localvoice.map.formatDistance
import com.icar03.localvoice.map.isRecentDeviceFix
import com.icar03.localvoice.model.ActionExecutionResult
import com.icar03.localvoice.model.PoiPlace
import com.icar03.localvoice.model.ShortcutManager
import com.icar03.localvoice.model.VehicleCapabilities
import com.icar03.localvoice.model.VoiceAction
import com.icar03.localvoice.nlu.PoiMatcher
import com.icar03.localvoice.nlu.navigationParams
import org.json.JSONArray
import org.json.JSONObject

/**
 * Xiaozhi Device-side MCP Server (JSON-RPC 2.0 over WebSocket `type: "mcp"`).
 * Supports both legacy MCP (2024-11-05) and modern MCP (2026-07-28) per official
 * 78/xiaozhi-esp32 docs/mcp-protocol_zh.md.
 *
 * Exposes 9 iCAR 03 tools (dynamically pruned by VehicleCapabilities + custom shortcuts):
 * - self.car.batch_control
 * - self.car.run_scene
 * - self.car.navigate
 * - self.car.get_status
 * - self.car.search_place
 * - self.car.check_traffic
 * - self.car.list_places
 * - self.car.add_place
 * - self.car.remove_place
 */
class XiaozhiMcpServer internal constructor(
    private val executor: VoiceVehicleExecutor,
    private val poiMatcher: PoiMatcher,
    private val isDryRunProvider: () -> Boolean,
    private val capabilitiesProvider: () -> VehicleCapabilities = { VehicleCapabilities.fullForTesting() },
    private val sensitiveConfirmEnabledProvider: () -> Boolean = { true },
    private val shortcutManager: ShortcutManager = ShortcutManager(),
    private val onSavePlaces: (List<PoiPlace>) -> Unit = { poiMatcher.setPlaces(it) },
    private val onToolExecuted: (toolName: String, results: List<ActionExecutionResult>) -> Unit = { _, _ -> },
    private val onPendingConfirmation: (pendingSummary: String) -> Unit = {},
    private val placeContext: PlaceContextProvider? = null,
) {

    companion object {
        private const val SERVER_NAME = "icar03-car-voice"
        private const val SERVER_VERSION = BuildConfig.VERSION_NAME
        private const val VERSION_MODERN = "2026-07-28"
        private const val VERSION_LEGACY = "2024-11-05"
    }

    fun handleMcpMessage(outerMsg: JSONObject): String? {
        val sessionId = outerMsg.optString("session_id", "")
        val payload = outerMsg.optJSONObject("payload") ?: return null
        val method = payload.optString("method", "")
        val hasId = payload.has("id") && !payload.isNull("id")
        val rawId = if (hasId) payload.get("id") else null

        if (!hasId) return null

        val params = payload.optJSONObject("params")
        val meta = params?.optJSONObject("_meta")
        val requestedModernVersion = meta?.optString("io.modelcontextprotocol/protocolVersion", "").orEmpty()
        val isModern = method == "server/discover" || requestedModernVersion.isNotEmpty()

        val responsePayload: JSONObject = when (method) {
            "server/discover" -> handleDiscover(rawId!!, requestedModernVersion)
            "initialize" -> handleInitialize(rawId!!)
            "tools/list" -> handleToolsList(rawId!!, isModern, requestedModernVersion)
            "tools/call" -> handleToolsCall(rawId!!, params, isModern, requestedModernVersion)
            else -> buildError(rawId!!, -32601, "Method not found: $method")
        }

        return JSONObject().apply {
            if (sessionId.isNotEmpty()) put("session_id", sessionId)
            put("type", "mcp")
            put("payload", responsePayload)
        }.toString()
    }

    private fun handleDiscover(id: Any, requestedVersion: String): JSONObject {
        if (requestedVersion.isNotEmpty() && requestedVersion != VERSION_MODERN) {
            return buildUnsupportedVersionError(id, requestedVersion)
        }
        val result = JSONObject()
            .put("resultType", "complete")
            .put("supportedVersions", JSONArray().put(VERSION_MODERN).put(VERSION_LEGACY))
            .put("capabilities", JSONObject().put("tools", JSONObject()))
            .put("ttlMs", 60000)
            .put("cacheScope", "private")
            .put("_meta", serverInfoMeta())
        return buildSuccess(id, result)
    }

    private fun handleInitialize(id: Any): JSONObject {
        val result = JSONObject()
            .put("protocolVersion", VERSION_LEGACY)
            .put("capabilities", JSONObject().put("tools", JSONObject()))
            .put("serverInfo", JSONObject().put("name", SERVER_NAME).put("version", SERVER_VERSION))
        return buildSuccess(id, result)
    }

    private fun handleToolsList(id: Any, isModern: Boolean, requestedVersion: String): JSONObject {
        if (isModern && requestedVersion != VERSION_MODERN) {
            return buildUnsupportedVersionError(id, requestedVersion)
        }
        val result = JSONObject().put("tools", buildToolDefinitions())
        if (isModern) {
            result.put("resultType", "complete")
            result.put("ttlMs", 60000)
            result.put("cacheScope", "private")
            result.put("_meta", serverInfoMeta())
        }
        return buildSuccess(id, result)
    }

    private fun handleToolsCall(
        id: Any,
        params: JSONObject?,
        isModern: Boolean,
        requestedVersion: String,
    ): JSONObject {
        if (isModern && requestedVersion != VERSION_MODERN) {
            return buildUnsupportedVersionError(id, requestedVersion)
        }
        val name = params?.optString("name", "").orEmpty()
        val args = params?.optJSONObject("arguments") ?: JSONObject()
        val dryRun = isDryRunProvider()

        return when (name) {
            "self.car.batch_control" -> executeBatchControlTool(id, args, dryRun, isModern)
            "self.car.run_scene" -> executeRunSceneTool(id, args, dryRun, isModern)
            "self.car.navigate" -> executeNavigateTool(id, args, dryRun, isModern)
            "self.car.get_status" -> executeGetStatusTool(id, dryRun, isModern)
            "self.car.search_place" -> executeSearchTool(id, args, isModern)
            "self.car.check_traffic" -> executeTrafficTool(id, args, isModern)
            "self.car.list_places" -> executeListPlacesTool(id, isModern)
            "self.car.add_place" -> executeAddPlaceTool(id, args, isModern)
            "self.car.remove_place" -> executeRemovePlaceTool(id, args, isModern)
            else -> buildError(id, -32602, "Unknown tool: $name")
        }
    }

    private fun executeRunSceneTool(
        id: Any,
        args: JSONObject,
        dryRun: Boolean,
        isModern: Boolean,
    ): JSONObject {
        val rawName = args.optString("name", "").trim()
        if (rawName.isEmpty()) {
            return buildToolTextResult(id, "缺少快捷组合名称 name", isError = true, isModern = isModern)
        }
        val matched = shortcutManager.match(rawName)
            ?: return buildToolTextResult(
                id,
                "未找到名为「$rawName」的快捷组合。当前可用：${shortcutManager.getAll().joinToString("、") { it.name }}",
                isError = true,
                isModern = isModern,
            )
        val confirmed = args.optBoolean("confirmed", false)
        return runBatchWithConfirmationGate(
            id = id,
            toolLabel = "self.car.run_scene(${matched.name})",
            prefix = "快捷组合「${matched.name}」：",
            actions = matched.actions,
            confirmed = confirmed,
            dryRun = dryRun,
            isModern = isModern,
        )
    }

    private fun executeBatchControlTool(
        id: Any,
        args: JSONObject,
        dryRun: Boolean,
        isModern: Boolean,
    ): JSONObject {
        val actionsArr = args.optJSONArray("actions")
        val actions = mutableListOf<VoiceAction>()
        if (actionsArr != null) {
            for (i in 0 until actionsArr.length()) {
                val item = actionsArr.optJSONObject(i) ?: continue
                val type = item.optString("type", "").trim()
                if (type.isEmpty()) continue
                val map = linkedMapOf<String, Any?>()
                val nestedParams = item.optJSONObject("params")
                if (nestedParams != null) {
                    val ks = nestedParams.keys()
                    while (ks.hasNext()) {
                        val k = ks.next()
                        map[k] = nestedParams.opt(k)
                    }
                }
                val ks = item.keys()
                while (ks.hasNext()) {
                    val k = ks.next()
                    if (k != "type" && k != "params") {
                        map[k] = item.opt(k)
                    }
                }
                actions.add(VoiceAction(type, map))
            }
        }
        if (actions.isEmpty()) {
            return buildToolTextResult(id, "未提供有效的 actions 控制列表", isError = true, isModern = isModern)
        }
        val confirmed = args.optBoolean("confirmed", false)
        return runBatchWithConfirmationGate(
            id = id,
            toolLabel = "self.car.batch_control",
            prefix = "",
            actions = actions,
            confirmed = confirmed,
            dryRun = dryRun,
            isModern = isModern,
        )
    }

    /**
     * Executes safe actions immediately while holding back sensitive actions (tailgate, sunroof,
     * door unlock, car_wash/camping/pet/wiper_maint) until the driver verbally confirms and the
     * assistant re-invokes with `confirmed=true`.
     */
    private fun runBatchWithConfirmationGate(
        id: Any,
        toolLabel: String,
        prefix: String,
        actions: List<VoiceAction>,
        confirmed: Boolean,
        dryRun: Boolean,
        isModern: Boolean,
    ): JSONObject {
        val caps = capabilitiesProvider()
        val needConfirm = sensitiveConfirmEnabledProvider() && !confirmed

        val immediate = mutableListOf<VoiceAction>()
        val pendingConfirm = mutableListOf<Pair<VoiceAction, String>>()

        actions.forEach { act ->
            val (supported, _) = caps.isActionSupported(act)
            val confirmReason = if (supported && needConfirm) VoiceVehicleExecutor.needsConfirmation(act) else null
            if (confirmReason != null) {
                pendingConfirm.add(act to confirmReason)
            } else {
                immediate.add(act)
            }
        }

        val outcomes = mutableListOf<ActionExecutionResult>()
        if (immediate.isNotEmpty()) {
            outcomes.addAll(executor.executeBatch(immediate, dryRun = dryRun))
        }
        pendingConfirm.forEach { (act, reason) ->
            outcomes.add(
                ActionExecutionResult(
                    action = act,
                    ok = false,
                    dryRun = dryRun,
                    message = "⏳ 需二次确认：$reason",
                )
            )
        }

        onToolExecuted(toolLabel, outcomes)

        val parts = mutableListOf<String>()
        if (immediate.isNotEmpty()) {
            parts.add(prefix + outcomes.take(immediate.size).joinToString("；") { it.message })
        }
        if (pendingConfirm.isNotEmpty()) {
            val pendingText = pendingConfirm.joinToString("、") { it.second }
            onPendingConfirmation(pendingText)
            parts.add(
                "⚠️ [需要二次确认] 以下关键操作尚未执行：$pendingText。" +
                    "请先语音向车主二次确认安全后再执行；等车主明确同意后，请携带 confirmed=true 重新调用工具完成执行！"
            )
        }
        val allOk = outcomes.all { it.ok }
        return buildToolTextResult(id, parts.joinToString("\n"), isError = !allOk, isModern = isModern)
    }

    private fun savedPlace(query: String): PoiPlace? {
        poiMatcher.match(query)?.let { return it.place }
        // Fuzzy matching deliberately skips one-character names such as 家.
        val places = poiMatcher.getPlaces()
        return places.getOrNull(PoiMatcher.indexOfName(places, query))
    }

    private fun executeNavigateTool(
        id: Any,
        args: JSONObject,
        dryRun: Boolean,
        isModern: Boolean,
    ): JSONObject {
        val rawDest = args.field("destination")
        if (rawDest.isEmpty()) {
            return buildToolTextResult(id, "缺少目的地参数 destination", isError = true, isModern = isModern)
        }

        val saved = savedPlace(rawDest)
        val params = when {
            saved?.hasCoordinates == true -> saved.navigationParams(rawDest)
            !args.isNull("lat") || !args.isNull("lon") -> linkedMapOf(
                "destination" to rawDest, "lat" to args.optDouble("lat"), "lon" to args.optDouble("lon")
            )
            else -> {
                val place = saved ?: PoiPlace(rawDest)
                val target = if (dryRun) place else place.resolveForNavigation(placeContext)
                target.navigationParams(rawDest)
            }
        }

        val outcome = executor.executeSingle(VoiceAction("navigate", params), dryRun = dryRun)
        onToolExecuted("self.car.navigate", listOf(outcome))
        return buildToolTextResult(id, outcome.message, isError = !outcome.ok, isModern = isModern)
    }

    private fun executeGetStatusTool(
        id: Any,
        dryRun: Boolean,
        isModern: Boolean,
    ): JSONObject {
        val outcome = executor.executeSingle(VoiceAction("read_state"), dryRun = dryRun)
        onToolExecuted("self.car.get_status", listOf(outcome))
        val mode = if (dryRun) "演练模式" else "实车模式"
        val location = placeContext?.currentLocation()?.description(System.currentTimeMillis()) ?: "暂未定位"
        return buildToolTextResult(id, "$mode；${outcome.message}；$location", isError = !outcome.ok, isModern = isModern)
    }

    private fun Throwable.searchMessage() = (this as? SearchServiceException)?.message ?: "查询暂不可用，请稍后重试"

    private fun executeSearchTool(id: Any, args: JSONObject, modern: Boolean): JSONObject {
        fun error(text: String) = buildToolTextResult(id, text, true, modern)
        val query = args.field("query")
        if (query.length !in 1..120) return error("请输入 1 至 120 字的地点关键词")
        val count = if (!args.has("limit")) 5 else (args.opt("limit") as? Number)?.toString()?.toIntOrNull()
        if (count == null || count < 1) return error("limit 应为正整数")
        val limit = count.coerceAtMost(8)
        val hits = placeContext?.searchPlaces(query, limit)?.getOrElse { return error(it.searchMessage()) }
            ?: return error("地点搜索不可用")
        if (hits.isEmpty()) return error("未找到相关地点，请补充城市或详细地名")
        val text = hits.take(limit).mapIndexed { index, candidate ->
            val place = candidate.place
            val distance = candidate.distanceMeters?.let { candidate.distanceOrigin + formatDistance(it) }
            listOfNotNull("${index + 1}. ${place.name}", distance, place.address.takeIf { it.isNotBlank() }).joinToString("，")
        }.joinToString("\n")
        return buildToolTextResult(id, text, false, modern)
    }

    private fun executeTrafficTool(id: Any, args: JSONObject, modern: Boolean): JSONObject {
        fun error(text: String) = buildToolTextResult(id, text, true, modern)
        val query = args.field("destination")
        if (query.length !in 1..120) return error("请输入 1 至 120 字的目的地")
        val context = placeContext?.takeIf { it.hasAmapKey } ?: return error(KEY_REQUIRED)
        val origin = context.trafficOrigin()?.takeIf { it.isRecentDeviceFix(System.currentTimeMillis()) }
            ?: return error(FIX_REQUIRED)
        val saved = savedPlace(query)
        val destination = saved?.takeIf { it.hasCoordinates }
            ?: context.searchPlaces(saved?.name ?: query, limit = 1).getOrElse { return error(it.searchMessage()) }
                .firstOrNull()?.place?.takeIf { it.hasCoordinates }
            ?: return error("未找到目的地坐标，请补充城市或详细地名")
        val summary = context.checkTraffic(origin, destination).getOrElse { return error(it.searchMessage()) }
        return buildToolTextResult(id, "前往${destination.name}，$summary", false, modern)
    }

    private fun executeListPlacesTool(id: Any, isModern: Boolean): JSONObject {
        val places = poiMatcher.getPlaces()
        val text = if (places.isEmpty()) {
            "暂无保存的常用地点"
        } else {
            places.joinToString("\n") { p ->
                val aliasPart = if (p.aliases.isNotEmpty()) " (别名:${p.aliases.joinToString("/")})" else ""
                val addrPart = if (p.address.isNotBlank()) " 地址:${p.address}" else ""
                "- ${p.name}$aliasPart$addrPart"
            }
        }
        return buildToolTextResult(id, text, isError = false, isModern = isModern)
    }

    private fun executeAddPlaceTool(id: Any, args: JSONObject, isModern: Boolean): JSONObject {
        val name = args.optString("name", "").trim()
        if (PoiMatcher.normalizeName(name).isEmpty()) {
            return buildToolTextResult(id, "缺少地点名称 name", isError = true, isModern = isModern)
        }

        val parsedAliases = mutableListOf<String>()
        val rawAliasesArr = args.optJSONArray("aliases")
        if (rawAliasesArr != null) {
            for (i in 0 until rawAliasesArr.length()) {
                val a = rawAliasesArr.optString(i, "").trim()
                if (a.isNotEmpty()) parsedAliases.add(a)
            }
        } else {
            val aliasStr = args.optString("aliases", "").trim()
            if (aliasStr.isNotEmpty()) {
                aliasStr.split(",", "，", "、", "/").map { it.trim() }.filter { it.isNotEmpty() }.forEach {
                    parsedAliases.add(it)
                }
            }
        }
        val address = args.optString("address", "").trim()
        val lat = if (args.has("lat") && !args.isNull("lat")) args.optDouble("lat") else null
        val lon = if (args.has("lon") && !args.isNull("lon")) args.optDouble("lon") else null

        val list = poiMatcher.getPlaces().toMutableList()
        val existingIdx = PoiMatcher.indexOfName(list, name)

        val updated = existingIdx >= 0
        val previous = list.getOrNull(existingIdx) ?: PoiPlace(name)
        val located = when {
            lat == null && lon == null -> previous
            lat != null && lon != null && PoiPlace.validCoordinates(lat, lon) -> previous.withManualPoint(lat to lon)
            else -> return buildToolTextResult(id, "请提供有效的纬度和经度", isError = true, isModern = isModern)
        }
        val savedPlace = located.copy(
            name = name,
            aliases = PoiMatcher.cleanAliases(name, previous.aliases + parsedAliases),
            address = address.ifBlank { located.address },
        )
        if (updated) list[existingIdx] = savedPlace else list.add(savedPlace)

        onSavePlaces(list)
        val aliasNote = if (savedPlace.aliases.isNotEmpty()) "（别名：${savedPlace.aliases.joinToString("/")}）" else ""
        val msg = "${if (updated) "已更新" else "已添加"}常用地点：${savedPlace.name}$aliasNote"
        val actionResult = ActionExecutionResult(
            action = VoiceAction("add_place", mapOf("name" to savedPlace.name)),
            ok = true,
            dryRun = false,
            message = msg,
        )
        onToolExecuted("self.car.add_place", listOf(actionResult))
        return buildToolTextResult(id, msg, isError = false, isModern = isModern)
    }

    private fun executeRemovePlaceTool(id: Any, args: JSONObject, isModern: Boolean): JSONObject {
        val rawName = args.optString("name", "").trim()
        if (rawName.isEmpty()) {
            return buildToolTextResult(id, "缺少要删除的地点名称 name", isError = true, isModern = isModern)
        }

        val list = poiMatcher.getPlaces().toMutableList()
        var removeIdx = PoiMatcher.indexOfName(list, rawName)
        if (removeIdx < 0) {
            val fuzzy = poiMatcher.match(rawName, minScore = 0.60)
            if (fuzzy != null) {
                removeIdx = list.indexOfFirst { it === fuzzy.place }
            }
        }
        if (removeIdx < 0) {
            return buildToolTextResult(id, "常用地点中未找到「$rawName」", isError = true, isModern = isModern)
        }

        val removed = list.removeAt(removeIdx)
        onSavePlaces(list)
        val msg = "已删除常用地点：${removed.name}"
        val actionResult = ActionExecutionResult(
            action = VoiceAction("remove_place", mapOf("name" to removed.name)),
            ok = true,
            dryRun = false,
            message = msg,
        )
        onToolExecuted("self.car.remove_place", listOf(actionResult))
        return buildToolTextResult(id, msg, isError = false, isModern = isModern)
    }

    fun buildToolDefinitions(): JSONArray {
        val caps = capabilitiesProvider()
        val supportedTypes = caps.supportedActionTypes()
        val unsupportedNames = caps.unsupportedFeatureNames()

        val unsupportedNotice = if (unsupportedNames.isNotEmpty()) {
            " 本车未配备[${unsupportedNames.joinToString("、")}]，切勿调用或假装已打开。"
        } else {
            ""
        }

        val batchProps = JSONObject()
            .put(
                "type",
                JSONObject()
                    .put("type", "string")
                    .put("description", supportedTypes.joinToString("|"))
            )
            .put("on", JSONObject().put("type", "boolean").put("description", "开关 true/false（含后雨刮/雾灯/除霜等）"))
            .put("mode", JSONObject().put("type", "string").put("description", "前雨刮off/low/high/auto;循环inner/outer;驾驶eco/comfort/sport/snow"))
            .put("dir", JSONObject().put("type", "string").put("description", "出风face/face_foot/foot/foot_defrost/defrost"))
            .put("tempC", JSONObject().put("type", "number").put("description", "温度18-32"))
            .put("zone", JSONObject().put("type", "string").put("description", "all/driver/passenger"))
            .put("level", JSONObject().put("type", "integer").put("description", "风速1-8/座椅0-3/亮度10-100"))
            .put("action", JSONObject().put("type", "string").put("description", "open/vent/close/tilt/half"))
            .put("area", JSONObject().put("type", "string").put("description", "all/fl/fr/rl/rr"))
            .put("lock", JSONObject().put("type", "boolean"))
        if (caps.driverSeatHeat || caps.passengerSeatHeat || caps.driverSeatVent || caps.passengerSeatVent || caps.driverSeatMassage || caps.passengerSeatMassage) {
            batchProps.put("seat", JSONObject().put("type", "string").put("description", "driver/passenger"))
        }
        if (caps.mirrorFold) {
            batchProps.put("fold", JSONObject().put("type", "boolean"))
        }

        val batchSchema = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put(
                        "actions",
                        JSONObject()
                            .put("type", "array")
                            .put("description", "批量车控动作列表")
                            .put(
                                "items",
                                JSONObject()
                                    .put("type", "object")
                                    .put("properties", batchProps)
                                    .put("required", JSONArray().put("type"))
                            )
                    )
                    .put(
                        "confirmed",
                        JSONObject()
                            .put("type", "boolean")
                            .put("description", "尾门/天窗/解锁车门/特殊模式等关键操作二次确认后传true")
                    )
            )
            .put("required", JSONArray().put("actions"))

        val scenes = shortcutManager.getAll()
        val sceneSummary = if (scenes.isEmpty()) {
            "暂无自定义组合"
        } else {
            scenes.take(8).joinToString("；") { sc ->
                val trig = if (sc.triggers.isNotEmpty()) "(${sc.triggers.take(2).joinToString("/")})" else ""
                "${sc.name}$trig"
            }.take(160)
        }
        val runSceneSchema = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put("name", JSONObject().put("type", "string").put("description", "快捷组合名称或触发词"))
                    .put("confirmed", JSONObject().put("type", "boolean").put("description", "二次确认后传true"))
            )
            .put("required", JSONArray().put("name"))

        val navSchema = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put("destination", JSONObject().put("type", "string").put("description", "目的地名称，会自动对照常用地点表模糊纠偏"))
                    .put("lat", JSONObject().put("type", "number").put("description", "可选纬度"))
                    .put("lon", JSONObject().put("type", "number").put("description", "可选经度"))
            )
            .put("required", JSONArray().put("destination"))

        val addPlaceSchema = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put("name", JSONObject().put("type", "string").put("description", "准确地名（如：远大城市广场、家、公司）"))
                    .put(
                        "aliases",
                        JSONObject()
                            .put("type", "array")
                            .put("items", JSONObject().put("type", "string"))
                            .put("description", "可选别名列表（如：[\"远大广场\",\"远大商场\"]）")
                    )
                    .put("address", JSONObject().put("type", "string").put("description", "可选详细地址"))
                    .put("lat", JSONObject().put("type", "number").put("description", "可选纬度"))
                    .put("lon", JSONObject().put("type", "number").put("description", "可选经度"))
            )
            .put("required", JSONArray().put("name"))

        val removePlaceSchema = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject().put("name", JSONObject().put("type", "string").put("description", "要删除的常用地点名称或别名"))
            )
            .put("required", JSONArray().put("name"))

        val emptySchema = JSONObject().put("type", "object").put("properties", JSONObject())
        fun placeSchema(param: String, withLimit: Boolean = false): JSONObject {
            val fields = JSONObject().put(param, JSONObject().put("type", "string").put("maxLength", 120))
            if (withLimit) fields.put("limit", JSONObject().put("type", "integer")
                .put("minimum", 1).put("maximum", 8).put("default", 5))
            return JSONObject().put("type", "object").put("properties", fields).put("required", JSONArray().put(param))
        }

        return JSONArray()
            .put(
                JSONObject()
                    .put("name", "self.car.batch_control")
                    .put(
                        "description",
                        "批量控车，多指令合并传入。若匹配自定义组合请优先调 run_scene。电尾门/天窗/解锁车门等关键操作会返回二次确认提示，需先询问车主同意后再传 confirmed=true。$unsupportedNotice"
                    )
                    .put("inputSchema", batchSchema)
            )
            .put(
                JSONObject()
                    .put("name", "self.car.run_scene")
                    .put(
                        "description",
                        "优先执行车主自定义的快捷操作组合。当前可用：$sceneSummary。"
                    )
                    .put("inputSchema", runSceneSchema)
            )
            .put(
                JSONObject()
                    .put("name", "self.car.navigate")
                    .put("description", "启动高德导航，优先常用地点，否则尝试联网匹配。")
                    .put("inputSchema", navSchema)
            )
            .put(
                JSONObject()
                    .put("name", "self.car.get_status")
                    .put("description", "查询位置、模式、挡位、电量、续航、温度、空调和可用天窗状态。")
                    .put("inputSchema", emptySchema)
            )
            .put(JSONObject().put("name", "self.car.search_place")
                .put("description", "搜索附近或指定城市的地点，返回名称、距离和地址供选择。")
                .put("inputSchema", placeSchema("query", withLimit = true)))
            .put(JSONObject().put("name", "self.car.check_traffic")
                .put("description", "查询去目的地的高德实时驾车路况、距离和耗时。")
                .put("inputSchema", placeSchema("destination")))
            .put(
                JSONObject()
                    .put("name", "self.car.list_places")
                    .put("description", "查看车主保存的常用导航地点及别名列表。")
                    .put("inputSchema", emptySchema)
            )
            .put(
                JSONObject()
                    .put("name", "self.car.add_place")
                    .put("description", "帮车主添加或更新一个常用导航地址（含准确名称、别名、可选地址与经纬度），保存后以后导航可自动模糊纠偏。")
                    .put("inputSchema", addPlaceSchema)
            )
            .put(
                JSONObject()
                    .put("name", "self.car.remove_place")
                    .put("description", "从车主的常用导航地点列表中删除指定地址。")
                    .put("inputSchema", removePlaceSchema)
            )
    }

    private fun buildToolTextResult(
        id: Any,
        text: String,
        isError: Boolean,
        isModern: Boolean,
    ): JSONObject {
        val result = JSONObject()
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))
            .put("isError", isError)
        if (isModern) {
            result.put("resultType", "complete")
            result.put("_meta", serverInfoMeta())
        }
        return buildSuccess(id, result)
    }

    private fun serverInfoMeta(): JSONObject =
        JSONObject().put(
            "io.modelcontextprotocol/serverInfo",
            JSONObject().put("name", SERVER_NAME).put("version", SERVER_VERSION)
        )

    private fun buildSuccess(id: Any, result: JSONObject): JSONObject =
        JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id)
            .put("result", result)

    private fun buildError(id: Any, code: Int, message: String, data: JSONObject? = null): JSONObject {
        val err = JSONObject().put("code", code).put("message", message)
        if (data != null) err.put("data", data)
        return JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id)
            .put("error", err)
    }

    private fun buildUnsupportedVersionError(id: Any, requested: String): JSONObject =
        buildError(
            id,
            -32022,
            "Unsupported protocol version",
            JSONObject()
                .put("supported", JSONArray().put(VERSION_MODERN).put(VERSION_LEGACY))
                .put("requested", requested)
        )
}
