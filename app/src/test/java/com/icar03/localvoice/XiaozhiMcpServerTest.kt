package com.icar03.localvoice

import com.icar03.localvoice.car.NavigationLauncher
import com.icar03.localvoice.car.VirtualCarTransport
import com.icar03.localvoice.car.VoiceVehicleExecutor
import com.icar03.localvoice.map.*
import com.icar03.localvoice.model.CoordinateSystem
import com.icar03.localvoice.model.PoiPlace
import com.icar03.localvoice.model.ShortcutManager
import com.icar03.localvoice.model.VehicleCapabilities
import com.icar03.localvoice.model.VehicleTrimPreset
import com.icar03.localvoice.nlu.PoiMatcher
import com.icar03.localvoice.xiaozhi.XiaozhiMcpServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class XiaozhiMcpServerTest {

    private class FakeTransport : VirtualCarTransport {
        val intCalls = mutableListOf<Triple<Int, Int, Int>>()
        override fun isConnected(): Boolean = true
        override fun getInt(signalId: Int, area: Int): Int = when (signalId) {
            597 -> 11
            257 -> 2
            266 -> 4
            536 -> 12
            else -> 320
        }
        override fun getFloat(signalId: Int, area: Int): Float = when (signalId) {
            VoiceVehicleExecutor.SIG_EV_BATTERY_SOC -> 82.0f
            VoiceVehicleExecutor.SIG_HVAC_TEMP_SET -> if (area == 4096) 23f else 24f
            VoiceVehicleExecutor.SIG_HVAC_IN_OUT_TEMP -> if (area == 1) 23.0f else 18.0f
            else -> 0f
        }
        override fun sendInt(signalId: Int, area: Int, value: Int) {
            intCalls.add(Triple(signalId, area, value))
        }
        override fun sendFloat(signalId: Int, area: Int, value: Float) {}
    }

    private class FakeNavigator : NavigationLauncher {
        val destinations = mutableListOf<String>()
        val places = mutableListOf<PoiPlace>()
        override fun launchNavigation(place: PoiPlace): Result<String> {
            places.add(place)
            destinations.add(place.name)
            return Result.success("AMAP:${place.name}")
        }
    }

    private class FakePlaces : PlaceContextProvider {
        override var hasAmapKey = true
        var point: UserLocation? = UserLocation(23.04, 113.75, "广东省", "东莞市", "莞城街道", "gps", System.currentTimeMillis())
        val mall = PoiPlace("东莞东城万达广场", address = "广东省东莞市东城区东纵路", lat = 23.03, lon = 113.79)
        val queries = mutableListOf<Pair<String, Int>>()
        var results = Result.success(listOf(PlaceCandidate(mall, distanceMeters = 3200.0, distanceOrigin = "距当前位置")))
        var routed: PoiPlace? = null
        override fun currentLocation() = point
        override fun searchPlaces(query: String, limit: Int): Result<List<PlaceCandidate>> {
            queries += query to limit
            return results
        }
        override fun trafficOrigin() = point
        override fun checkTraffic(origin: UserLocation, destination: PoiPlace): Result<String> {
            assertEquals(point, origin)
            routed = destination
            return Result.success("全程 4.9 公里，预计约 18 分钟，7 个红绿灯，拥堵 0.4 公里")
        }
    }

    private fun server(provider: FakePlaces, nav: FakeNavigator = FakeNavigator(),
                       saved: List<PoiPlace> = emptyList(), dry: Boolean = false) = XiaozhiMcpServer(
        executor = VoiceVehicleExecutor(FakeTransport(), nav),
        poiMatcher = PoiMatcher(saved),
        isDryRunProvider = { dry },
        placeContext = provider,
    )

    private fun XiaozhiMcpServer.call(tool: String, args: String = "{}", error: Boolean = false): String {
        val request = JSONObject("""{"type":"mcp","payload":{"jsonrpc":"2.0","id":11,"method":"tools/call",
            "params":{"name":"self.car.$tool","arguments":$args}}}""")
        val result = JSONObject(handleMcpMessage(request)!!).getJSONObject("payload").getJSONObject("result")
        assertEquals(result.toString(), error, result.getBoolean("isError"))
        return result.getJSONArray("content").getJSONObject(0).getString("text")
    }

    @Test fun statusReportsModeVehicleSignalsAndDistinguishesIpFromDevice() {
        val provider = FakePlaces()
        val text = server(provider).call("get_status")
        for (label in listOf("实车模式", "P挡", "空调开启", "主驾设定 23.0℃", "副驾设定 24.0℃",
            "风速 4 档", "天窗翘起", "当前位置：广东省东莞市莞城街道")) assertTrue(text, label in text)
        provider.point = UserLocation(39.9, 116.4, "北京市", "北京市", source = "ip")
        val sample = server(provider, dry = true).call("get_status")
        assertTrue("演练模式" in sample && "当前城市：北京市（IP定位）" in sample)
        assertFalse("当前位置" in sample)
    }

    @Test fun navigateResolvesOnlyUnknownDestinationsWithoutCallerCoordinates() {
        val provider = FakePlaces()
        val nav = FakeNavigator()
        val home = PoiPlace("家", lat = 23.1, lon = 113.6, coordinateSystem = CoordinateSystem.WGS84)
        val mcp = server(provider, nav, listOf(home))
        mcp.call("navigate", """{"destination":"最近的万达"}""")
        mcp.call("navigate", """{"destination":"家"}""")
        mcp.call("navigate", """{"destination":"测试门口","lat":23.2,"lon":113.8}""")
        assertEquals(listOf("最近的万达" to 1), provider.queries)
        assertEquals(listOf(provider.mall.copy(address = ""), home, PoiPlace("测试门口", lat = 23.2, lon = 113.8)), nav.places)
    }

    @Test fun navigationFallsBackToOriginalKeywordOnFailureEmptyOrMissingKey() {
        val provider = FakePlaces()
        val nav = FakeNavigator()
        val mcp = server(provider, nav)
        provider.results = Result.failure(SearchServiceException("无网络"))
        mcp.call("navigate", """{"destination":"附近公园"}""")
        provider.results = Result.success(emptyList())
        mcp.call("navigate", """{"destination":"深圳北站"}""")
        provider.hasAmapKey = false
        mcp.call("navigate", """{"destination":"广州南站"}""")
        assertEquals(2, provider.queries.size)
        assertEquals(listOf("附近公园", "深圳北站", "广州南站"), nav.destinations)
        assertTrue(nav.places.none { it.hasCoordinates })
    }

    @Test fun savedWorkAddressResolvesThroughAmapButUnconfiguredHomeSkipsSearch() {
        val provider = FakePlaces()
        val nav = FakeNavigator()
        val work = PoiPlace("公司", listOf("单位"), "东莞市东城区东纵路")
        val home = PoiPlace("家", listOf("回家"))
        val mcp = server(provider, nav, listOf(work, home))
        mcp.call("navigate", """{"destination":"单位"}""")
        mcp.call("navigate", """{"destination":"回家"}""")
        assertEquals(listOf(work.address to 1), provider.queries)
        assertEquals(provider.mall.copy(address = ""), nav.places.first())
        assertEquals(PoiPlace("家"), nav.places.last())
    }

    @Test fun searchNumbersPlacesWithDistancesAndLimitsResults() {
        val provider = FakePlaces()
        val mcp = server(provider)
        val text = mcp.call("search_place", """{"query":"附近万达"}""")
        assertTrue("1. 东莞东城万达广场" in text && "距当前位置3.2 km" in text && provider.mall.address in text)
        provider.hasAmapKey = false
        mcp.call("search_place", """{"query":"深圳万达","limit":20}""")
        mcp.call("search_place", "{}", error = true)
        mcp.call("search_place", """{"query":"深圳万达","limit":1.5}""", error = true)
        assertEquals(listOf("附近万达" to 5, "深圳万达" to 8), provider.queries)
    }

    @Test fun trafficResolvesSavedAliasesAndSearchesOnlyForMissingCoordinates() {
        val provider = FakePlaces()
        val saved = PoiPlace("远大城市广场", listOf("远大"), lat = 23.1, lon = 113.6, coordinateSystem = CoordinateSystem.WGS84)
        val mcp = server(provider, saved = listOf(saved, PoiPlace("万达广场", listOf("万达"))))
        val text = mcp.call("check_traffic", """{"destination":"远大"}""")
        assertTrue("远大城市广场" in text && "18 分钟" in text && "拥堵 0.4 公里" in text)
        assertEquals(saved, provider.routed)
        assertTrue(provider.queries.isEmpty())
        mcp.call("check_traffic", """{"destination":"万达"}""")
        assertEquals(listOf("万达广场" to 1), provider.queries)
        assertEquals(provider.mall, provider.routed)
    }

    @Test fun trafficRequiresAKeyAndRecentPhysicalLocation() {
        val provider = FakePlaces()
        val mcp = server(provider)
        val args = """{"destination":"东莞东城万达广场"}"""
        provider.point = null
        assertTrue("精确位置" in mcp.call("check_traffic", args, error = true))
        provider.point = UserLocation(23.0, 113.7, source = "ip")
        assertTrue("精确位置" in mcp.call("check_traffic", args, error = true))
        provider.point = UserLocation(23.0, 113.7, source = "gps", timestampMs = System.currentTimeMillis() - 400_000)
        assertTrue("精确位置" in mcp.call("check_traffic", args, error = true))
        provider.hasAmapKey = false
        assertTrue("高德 Web 服务 Key" in mcp.call("check_traffic", args, error = true))
        assertNull(provider.routed)
        assertTrue(provider.queries.isEmpty())
    }

    @Test
    fun supportsModernDiscoverAndToolsListUnder8000Bytes() {
        val transport = FakeTransport()
        val nav = FakeNavigator()
        val mcp = XiaozhiMcpServer(
            executor = VoiceVehicleExecutor(transport, nav, interActionDelayMs = 0L),
            poiMatcher = PoiMatcher(listOf(PoiPlace("远大城市广场", listOf("远大广场")))),
            isDryRunProvider = { false },
        )

        val discoverReq = JSONObject(
            """{"type":"mcp","payload":{"jsonrpc":"2.0","id":10000,"method":"server/discover","params":{"_meta":{"io.modelcontextprotocol/protocolVersion":"2026-07-28","io.modelcontextprotocol/clientCapabilities":{}}}}}"""
        )
        val discoverResp = JSONObject(mcp.handleMcpMessage(discoverReq)!!)
        val dResult = discoverResp.getJSONObject("payload").getJSONObject("result")
        assertEquals("complete", dResult.getString("resultType"))
        assertEquals(10000, discoverResp.getJSONObject("payload").getInt("id"))

        val listReq = JSONObject(
            """{"type":"mcp","payload":{"jsonrpc":"2.0","id":"list-1","method":"tools/list","params":{"_meta":{"io.modelcontextprotocol/protocolVersion":"2026-07-28","io.modelcontextprotocol/clientCapabilities":{}}}}}"""
        )
        val listRespStr = mcp.handleMcpMessage(listReq)!!
        println("tools/list UTF-8 bytes = ${listRespStr.toByteArray(Charsets.UTF_8).size}")
        assertTrue("tools/list response must stay under 8000 bytes (was ${listRespStr.toByteArray().size})", listRespStr.toByteArray().size < 8000)
        val listResp = JSONObject(listRespStr)
        assertEquals("list-1", listResp.getJSONObject("payload").getString("id"))
        val tools = listResp.getJSONObject("payload").getJSONObject("result").getJSONArray("tools")
        assertEquals(9, tools.length())
        assertTrue("self.car.search_place" in listRespStr && "self.car.check_traffic" in listRespStr)
    }

    @Test
    fun supportsLegacyInitializeNotificationAndBatchControlAndFuzzyNavigate() {
        val transport = FakeTransport()
        val nav = FakeNavigator()
        val mcp = XiaozhiMcpServer(
            executor = VoiceVehicleExecutor(transport, nav, interActionDelayMs = 0L),
            poiMatcher = PoiMatcher(listOf(PoiPlace("远大城市广场", listOf("远大广场")))),
            isDryRunProvider = { false },
        )

        // Legacy initialize
        val initReq = JSONObject("""{"type":"mcp","payload":{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2024-11-05"}}}""")
        val initResp = JSONObject(mcp.handleMcpMessage(initReq)!!)
        assertEquals("2024-11-05", initResp.getJSONObject("payload").getJSONObject("result").getString("protocolVersion"))

        // Notification must return null
        val notif = JSONObject("""{"type":"mcp","payload":{"jsonrpc":"2.0","method":"notifications/initialized"}}""")
        assertNull(mcp.handleMcpMessage(notif))

        // Batch 3-command car control
        val batchReq = JSONObject()
            .put("session_id", "sess-1")
            .put("type", "mcp")
            .put(
                "payload",
                JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("id", 2)
                    .put("method", "tools/call")
                    .put(
                        "params",
                        JSONObject()
                            .put("name", "self.car.batch_control")
                            .put(
                                "arguments",
                                JSONObject().put(
                                    "actions",
                                    JSONArray()
                                        .put(JSONObject().put("type", "wiper_front").put("mode", "low"))
                                        .put(JSONObject().put("type", "mirror_heat").put("on", true))
                                        .put(JSONObject().put("type", "fog_light_rear").put("on", true))
                                )
                            )
                    )
            )

        val batchResp = JSONObject(mcp.handleMcpMessage(batchReq)!!)
        assertEquals("sess-1", batchResp.getString("session_id"))
        assertFalse(batchResp.getJSONObject("payload").getJSONObject("result").getBoolean("isError"))
        assertEquals(
            listOf(
                Triple(VoiceVehicleExecutor.SIG_WIPER_FRONT, 0, 2),
                Triple(VoiceVehicleExecutor.SIG_HVAC_DEFROSTER, 2, 2),
                Triple(VoiceVehicleExecutor.SIG_REAR_FOG_LIGHT, 0, 2),
            ),
            transport.intCalls,
        )

        // Fuzzy navigation call
        val navReq = JSONObject(
            """{"session_id":"sess-1","type":"mcp","payload":{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"self.car.navigate","arguments":{"destination":"远大生活广场"}}}}"""
        )
        val navResp = JSONObject(mcp.handleMcpMessage(navReq)!!)
        assertNotNull(navResp)
        assertEquals(listOf("远大城市广场"), nav.destinations)
    }

    @Test
    fun supportsVoiceAddUpdateAndRemoveFavoritePlaces() {
        val transport = FakeTransport()
        val nav = FakeNavigator()
        val matcher = PoiMatcher(listOf(PoiPlace("家")))
        var savedCount = 0
        val mcp = XiaozhiMcpServer(
            executor = VoiceVehicleExecutor(transport, nav, interActionDelayMs = 0L),
            poiMatcher = matcher,
            isDryRunProvider = { false },
            onSavePlaces = { updated ->
                savedCount++
                matcher.setPlaces(updated)
            },
        )

        // 1. Add a new favorite place via voice MCP
        val addReq = JSONObject(
            """{"session_id":"s2","type":"mcp","payload":{"jsonrpc":"2.0","id":10,"method":"tools/call","params":{"name":"self.car.add_place","arguments":{"name":"万象城","aliases":["万象商场"],"address":"科技路88号"}}}}"""
        )
        val addResp = JSONObject(mcp.handleMcpMessage(addReq)!!)
        assertFalse(addResp.getJSONObject("payload").getJSONObject("result").getBoolean("isError"))
        assertEquals(1, savedCount)
        assertEquals(2, matcher.getPlaces().size)

        // 2. Upsert same place with extra alias & coordinates
        val upsertReq = JSONObject(
            """{"session_id":"s2","type":"mcp","payload":{"jsonrpc":"2.0","id":11,"method":"tools/call","params":{"name":"self.car.add_place","arguments":{"name":"万象城","aliases":["大万象"],"lat":31.2,"lon":121.4}}}}"""
        )
        val upsertResp = JSONObject(mcp.handleMcpMessage(upsertReq)!!)
        assertFalse(upsertResp.getJSONObject("payload").getJSONObject("result").getBoolean("isError"))
        assertEquals(2, matcher.getPlaces().size)
        val stored = matcher.getPlaces().first { it.name == "万象城" }
        assertEquals(listOf("万象商场", "大万象"), stored.aliases)
        assertEquals(31.2, stored.lat!!, 0.001)

        // 3. Navigate using fuzzy alias immediately works
        val navReq = JSONObject(
            """{"session_id":"s2","type":"mcp","payload":{"jsonrpc":"2.0","id":12,"method":"tools/call","params":{"name":"self.car.navigate","arguments":{"destination":"大万象"}}}}"""
        )
        mcp.handleMcpMessage(navReq)
        assertEquals(listOf("万象城"), nav.destinations)

        // 4. Remove by alias
        val rmReq = JSONObject(
            """{"session_id":"s2","type":"mcp","payload":{"jsonrpc":"2.0","id":13,"method":"tools/call","params":{"name":"self.car.remove_place","arguments":{"name":"万象商场"}}}}"""
        )
        val rmResp = JSONObject(mcp.handleMcpMessage(rmReq)!!)
        assertFalse(rmResp.getJSONObject("payload").getJSONObject("result").getBoolean("isError"))
        assertEquals(1, matcher.getPlaces().size)
        assertEquals("家", matcher.getPlaces()[0].name)
    }

    @Test
    fun voiceUpdatePreservesMapPinUntilNewManualCoordinatesAreProvided() {
        val point = PoiPlace("公司", address = "示例地址", lat = 39.9, lon = 116.4, coordinateSystem = CoordinateSystem.WGS84)
        val matcher = PoiMatcher(listOf(point))
        val nav = FakeNavigator()
        val mcp = XiaozhiMcpServer(
            executor = VoiceVehicleExecutor(FakeTransport(), nav, interActionDelayMs = 0L),
            poiMatcher = matcher,
            isDryRunProvider = { false },
            onSavePlaces = matcher::setPlaces,
        )
        fun call(tool: String, args: String) {
            val request = JSONObject(
                """{"type":"mcp","payload":{"jsonrpc":"2.0","id":6,"method":"tools/call","params":{"name":"self.car.$tool","arguments":$args}}}"""
            )
            val result = JSONObject(mcp.handleMcpMessage(request)!!).getJSONObject("payload").getJSONObject("result")
            assertFalse(result.getBoolean("isError"))
        }
        call("add_place", """{"name":"公司","aliases":["办公室"]}""")
        assertEquals(point.copy(aliases = listOf("办公室")), matcher.getPlaces().single())
        call("navigate", """{"destination":"办公室"}""")
        assertEquals(point.copy(address = ""), nav.places.single())
        call("add_place", """{"name":"公司","lat":31.2,"lon":121.4}""")
        assertEquals("", matcher.getPlaces().single().address)
        call("navigate", """{"destination":"办公室"}""")
        assertEquals(PoiPlace("公司", lat = 31.2, lon = 121.4), nav.places.last())
    }

    @Test
    fun prunesUnsupportedHardwareFromMcpSchemaAndBlocksInExecutor() {
        val transport = FakeTransport()
        val baseCaps = VehicleCapabilities.forPreset(VehicleTrimPreset.ICAR03_BASE)
        val exec = VoiceVehicleExecutor(
            transport = transport,
            interActionDelayMs = 0L,
            capabilitiesProvider = { baseCaps },
        )
        val mcp = XiaozhiMcpServer(
            executor = exec,
            poiMatcher = PoiMatcher(),
            isDryRunProvider = { false },
            capabilitiesProvider = { baseCaps },
        )

        // 1. Dynamic tools/list must NOT advertise fog_light_front or seat_heat for base trim
        val listReq = JSONObject("""{"type":"mcp","payload":{"jsonrpc":"2.0","id":20,"method":"tools/list"}}""")
        val listRespStr = mcp.handleMcpMessage(listReq)!!
        assertFalse("fog_light_front must be pruned from schema", listRespStr.contains("fog_light_front"))
        assertFalse("seat_heat must be pruned from schema", listRespStr.contains("seat_heat"))
        assertTrue("wiper_rear must remain in schema", listRespStr.contains("wiper_rear"))
        assertTrue("fog_light_rear must remain in schema", listRespStr.contains("fog_light_rear"))
        assertTrue("Schema must explicitly state unsupported hardware", listRespStr.contains("前雾灯") && listRespStr.contains("座椅加热"))

        // 2. If LLM still hallucinates fog_light_front + seat_heat alongside wiper_rear, gate blocks unsupported & runs supported
        val hallReq = JSONObject()
            .put("type", "mcp")
            .put(
                "payload",
                JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("id", 21)
                    .put("method", "tools/call")
                    .put(
                        "params",
                        JSONObject()
                            .put("name", "self.car.batch_control")
                            .put(
                                "arguments",
                                JSONObject().put(
                                    "actions",
                                    JSONArray()
                                        .put(JSONObject().put("type", "fog_light_front").put("on", true))
                                        .put(JSONObject().put("type", "seat_heat").put("level", 2))
                                        .put(JSONObject().put("type", "wiper_rear").put("on", true))
                                        .put(JSONObject().put("type", "fog_light_rear").put("on", true))
                                )
                            )
                    )
            )
        val hallResp = JSONObject(mcp.handleMcpMessage(hallReq)!!)
        val resultText = hallResp.getJSONObject("payload").getJSONObject("result").getJSONArray("content").getJSONObject(0).getString("text")
        assertTrue(resultText.contains("本车未配备前雾灯"))
        assertTrue(resultText.contains("本车未配备主驾座椅加热"))
        // Only wiper_rear (#609) and fog_light_rear (#542) should reach CAN
        assertEquals(
            listOf(
                Triple(VoiceVehicleExecutor.SIG_WIPER_REAR, 0, 2),
                Triple(VoiceVehicleExecutor.SIG_REAR_FOG_LIGHT, 0, 2),
            ),
            transport.intCalls,
        )
    }

    @Test
    fun runsCustomUserShortcutViaMcpRunScene() {
        val transport = FakeTransport()
        val baseCaps = VehicleCapabilities.forPreset(VehicleTrimPreset.ICAR03_BASE)
        val exec = VoiceVehicleExecutor(
            transport = transport,
            interActionDelayMs = 0L,
            capabilitiesProvider = { baseCaps },
        )
        val mcp = XiaozhiMcpServer(
            executor = exec,
            poiMatcher = PoiMatcher(),
            isDryRunProvider = { false },
            capabilitiesProvider = { baseCaps },
            shortcutManager = ShortcutManager(),
        )

        val sceneReq = JSONObject(
            """{"type":"mcp","payload":{"jsonrpc":"2.0","id":30,"method":"tools/call","params":{"name":"self.car.run_scene","arguments":{"name":"下雨了"}}}}"""
        )
        val sceneResp = JSONObject(mcp.handleMcpMessage(sceneReq)!!)
        val result = sceneResp.getJSONObject("payload").getJSONObject("result")
        assertFalse(result.getBoolean("isError"))
        val txt = result.getJSONArray("content").getJSONObject(0).getString("text")
        assertTrue(txt.contains("下雨模式"))
        // Must turn on front wiper(auto=4), rear wiper(#609), mirror heat(#263,2), front defrost(#263,1), rear fog(#542)
        assertEquals(
            listOf(
                Triple(VoiceVehicleExecutor.SIG_WIPER_FRONT, 0, 4),
                Triple(VoiceVehicleExecutor.SIG_WIPER_REAR, 0, 2),
                Triple(VoiceVehicleExecutor.SIG_HVAC_DEFROSTER, 2, 2),
                Triple(VoiceVehicleExecutor.SIG_HVAC_DEFROSTER, 1, 2),
                Triple(VoiceVehicleExecutor.SIG_REAR_FOG_LIGHT, 0, 2),
            ),
            transport.intCalls,
        )
    }

    @Test
    fun holdsSensitiveTailgateAndSunroofUntilConfirmedTrue() {
        val transport = FakeTransport()
        val fullCaps = VehicleCapabilities.fullForTesting()
        val exec = VoiceVehicleExecutor(
            transport = transport,
            interActionDelayMs = 0L,
            capabilitiesProvider = { fullCaps },
        )
        val pendingCallbacks = mutableListOf<String>()
        val mcp = XiaozhiMcpServer(
            executor = exec,
            poiMatcher = PoiMatcher(),
            isDryRunProvider = { false },
            capabilitiesProvider = { fullCaps },
            sensitiveConfirmEnabledProvider = { true },
            onPendingConfirmation = { pendingCallbacks.add(it) },
        )

        fun buildCall(id: Int, confirmed: Boolean) = JSONObject()
            .put("type", "mcp")
            .put(
                "payload",
                JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("id", id)
                    .put("method", "tools/call")
                    .put(
                        "params",
                        JSONObject()
                            .put("name", "self.car.batch_control")
                            .put(
                                "arguments",
                                JSONObject()
                                    .put("confirmed", confirmed)
                                    .put(
                                        "actions",
                                        JSONArray()
                                            .put(JSONObject().put("type", "dome_light").put("on", true))
                                            .put(JSONObject().put("type", "tailgate").put("action", "open"))
                                            .put(JSONObject().put("type", "sunroof").put("action", "open"))
                                    )
                            )
                    )
            )

        // 1. First call without confirmed=true -> dome_light executes immediately, tailgate & sunroof held for confirmation
        val firstResp = JSONObject(mcp.handleMcpMessage(buildCall(40, confirmed = false))!!)
        val firstTxt = firstResp.getJSONObject("payload").getJSONObject("result").getJSONArray("content").getJSONObject(0).getString("text")
        assertTrue(firstTxt.contains("需要二次确认"))
        assertTrue(firstTxt.contains("电动尾门"))
        assertTrue(firstTxt.contains("电动天窗"))
        assertEquals(1, pendingCallbacks.size)
        assertEquals(
            listOf(Triple(VoiceVehicleExecutor.SIG_DOME_LIGHT, 0, 2)),
            transport.intCalls,
        )

        // 2. Second call after user verbally confirms (confirmed=true) -> executes tailgate & sunroof cleanly
        transport.intCalls.clear()
        val secondResp = JSONObject(mcp.handleMcpMessage(buildCall(41, confirmed = true))!!)
        assertFalse(secondResp.getJSONObject("payload").getJSONObject("result").getBoolean("isError"))
        assertEquals(1, pendingCallbacks.size) // must NOT trigger again once confirmed=true
        assertEquals(
            listOf(
                Triple(VoiceVehicleExecutor.SIG_DOME_LIGHT, 0, 2),
                Triple(VoiceVehicleExecutor.SIG_TAILGATE_POS, 0, 100),
                Triple(VoiceVehicleExecutor.SIG_SUNROOF_POS, 0, 11),
            ),
            transport.intCalls,
        )
    }
}
