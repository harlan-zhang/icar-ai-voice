package com.icar03.localvoice

import com.icar03.localvoice.car.NavigationLauncher
import com.icar03.localvoice.car.VirtualCarTransport
import com.icar03.localvoice.car.VoiceVehicleExecutor
import com.icar03.localvoice.model.PoiPlace
import com.icar03.localvoice.model.VehicleCapabilities
import com.icar03.localvoice.model.VoiceAction
import com.icar03.localvoice.nlu.PoiMatcher
import com.icar03.localvoice.nlu.VoiceActionParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalVoiceUnitTests {

    private open class FakeTransport(
        var connected: Boolean = true,
        var gear: Int = VoiceVehicleExecutor.GEAR_P,
    ) : VirtualCarTransport {
        val intCalls = mutableListOf<Triple<Int, Int, Int>>()
        val floatCalls = mutableListOf<Triple<Int, Int, Float>>()

        override fun isConnected(): Boolean = connected
        override fun getInt(signalId: Int, area: Int): Int = when (signalId) {
            VoiceVehicleExecutor.SIG_RANGE_KM -> 312
            VoiceVehicleExecutor.SIG_GEAR -> gear
            else -> 0
        }
        override fun getFloat(signalId: Int, area: Int): Float = when (signalId) {
            VoiceVehicleExecutor.SIG_EV_BATTERY_SOC -> 78.5f
            VoiceVehicleExecutor.SIG_HVAC_IN_OUT_TEMP -> if (area == 1) 24.5f else 19.0f
            else -> 0f
        }
        override fun sendInt(signalId: Int, area: Int, value: Int) {
            intCalls.add(Triple(signalId, area, value))
        }
        override fun sendFloat(signalId: Int, area: Int, value: Float) {
            floatCalls.add(Triple(signalId, area, value))
        }
    }

    private class FakeNavigator : NavigationLauncher {
        val launches = mutableListOf<Triple<String, Double?, Double?>>()
        override fun launchNavigation(place: PoiPlace): Result<String> {
            launches.add(Triple(place.name, place.lat, place.lon))
            return Result.success("NAV:${place.name}")
        }
    }

    @Test fun readsGearClimateAndSunroofWithCorrectAreasAndValues() {
        val transport = object : FakeTransport() {
            var roof = 12
            var power = 2
            override fun getInt(signalId: Int, area: Int): Int = when (signalId) {
                257 -> power
                266 -> 8
                536 -> roof
                else -> super.getInt(signalId, area)
            }
            override fun getFloat(signalId: Int, area: Int) = when (signalId to area) {
                265 to 4096 -> 16f
                265 to 8192 -> 33f
                else -> super.getFloat(signalId, area)
            }
        }
        val executor = VoiceVehicleExecutor(transport)
        fun state() = executor.executeSingle(VoiceAction("read_state"), false).message
        for ((value, label) in mapOf(1 to "D挡", 9 to "R挡", 10 to "N挡", 11 to "P挡")) {
            transport.gear = value
            assertTrue(label in state())
        }
        val text = state()
        for (label in listOf("电量 78.5%", "续航 312km", "车内 24.5℃", "车外 19.0℃", "空调开启",
            "主驾设定 16.0℃", "副驾设定 33.0℃", "风速 8 档", "天窗翘起")) assertTrue(text, label in text)
        transport.roof = 11
        transport.power = 1
        assertTrue("天窗开启" in state() && "空调关闭" in state())
        transport.roof = 1
        assertTrue("天窗关闭" in state())
    }

    @Test fun unavailableOrOutOfRangeSignalsAreOmittedIndependently() {
        val transport = object : FakeTransport() {
            override fun getInt(signalId: Int, area: Int): Int = when (signalId) {
                257 -> error("Unsupported")
                771 -> 312
                266 -> 9
                else -> -1
            }
            override fun getFloat(signalId: Int, area: Int): Float = when (area) {
                4096 -> 15.5f
                8192 -> 33.5f
                1 -> error("Unavailable")
                else -> Float.NaN
            }
        }
        val result = VoiceVehicleExecutor(transport).executeSingle(VoiceAction("read_state"), false)
        assertTrue(result.ok)
        assertEquals("续航 312km", result.message)
    }

    @Test fun dryRunReadsNothingAndUnavailableSunroofIsNeverQueried() {
        val reads = mutableListOf<Int>()
        val transport = object : FakeTransport() {
            override fun getInt(signalId: Int, area: Int) = super.getInt(signalId, area).also { reads += signalId }
            override fun getFloat(signalId: Int, area: Int) = super.getFloat(signalId, area).also { reads += signalId }
        }
        val executor = VoiceVehicleExecutor(transport,
            capabilitiesProvider = { VehicleCapabilities.fullForTesting().copy(sunroof = false) })
        val action = VoiceAction("read_state")
        val sample = executor.executeSingle(action, true).message
        assertTrue("演练" in sample && "P挡" in sample && "空调" in sample)
        assertTrue(reads.isEmpty())
        assertFalse("天窗" in sample)
        assertFalse("天窗" in executor.executeSingle(action, false).message)
        assertTrue(597 in reads && 536 !in reads)
    }

    @Test
    fun poiMatcherCorrectsSlightlyWrongPlaceName() {
        val matcher = PoiMatcher(
            listOf(
                PoiPlace("远大城市广场", listOf("远大广场", "远大商场"), lat = 31.2304, lon = 121.4737),
                PoiPlace("万达广场", listOf("万达")),
            )
        )

        val match = matcher.match("远大生活广场")
        assertNotNull("Expected fuzzy match for 远大生活广场", match)
        assertEquals("远大城市广场", match!!.place.name)
        assertTrue("Score should be well above threshold: ${match.score}", match.score >= 0.65)

        val withPrefix = matcher.match("导航去远大生活广场")
        assertNotNull(withPrefix)
        assertEquals("远大城市广场", withPrefix!!.place.name)

        val unrelated = matcher.match("北京天安门")
        assertNull("Unrelated place must not match", unrelated)
    }

    @Test
    fun poiJsonRoundTripPreservesFields() {
        val src = listOf(
            PoiPlace("远大城市广场", listOf("远大广场"), "示例地址", 31.23, 121.47),
            PoiPlace("公司", listOf("单位")),
        )
        val decoded = PoiMatcher.fromJson(PoiMatcher.toJson(src))
        assertEquals(2, decoded.size)
        assertEquals("远大城市广场", decoded[0].name)
        assertEquals(listOf("远大广场"), decoded[0].aliases)
        assertEquals(31.23, decoded[0].lat!!, 0.0001)
        assertNull(decoded[1].lat)
    }

    @Test
    fun ruleParserHandlesThreeSimultaneousVehicleCommands() {
        val matcher = PoiMatcher()
        val parsed = VoiceActionParser.parseWithRules("打开雨刮、打开后视镜加热、打开雾灯", matcher)
        assertEquals(3, parsed.actions.size)
        assertEquals("wiper_front", parsed.actions[0].type)
        assertEquals("low", parsed.actions[0].params["mode"])
        assertEquals("mirror_heat", parsed.actions[1].type)
        assertEquals(true, parsed.actions[1].params["on"])
        assertEquals("fog_light_rear", parsed.actions[2].type)
        assertEquals(true, parsed.actions[2].params["on"])
    }

    @Test
    fun ruleParserHandlesUnpunctuatedMultiCommandsAndComplexClimate() {
        val matcher = PoiMatcher()
        val unpunctuated = VoiceActionParser.parseWithRules("打开雨刮打开后视镜加热打开雾灯", matcher)
        assertEquals(listOf("wiper_front", "mirror_heat", "fog_light_rear"), unpunctuated.actions.map { it.type })

        val complex = VoiceActionParser.parseWithRules("主驾调到23度，打开座椅加热一档，天窗翘起", matcher)
        assertEquals(listOf("hvac_temp", "seat_heat", "sunroof"), complex.actions.map { it.type })
        assertEquals(23.0f, (complex.actions[0].params["tempC"] as Number).toFloat(), 0.01f)
        assertEquals("driver", complex.actions[0].params["zone"])
        assertEquals(1, complex.actions[1].params["level"])
        assertEquals("tilt", complex.actions[2].params["action"])
    }

    @Test
    fun llmJsonParserHandlesThinkTagsCodeFencesAndPoiPostCorrection() {
        val matcher = PoiMatcher(listOf(PoiPlace("远大城市广场", lat = 31.1, lon = 121.2)))
        val raw = """
            <think>用户想去远大城市广场</think>
            ```json
            {"actions":[{"type":"navigate","params":{"destination":"远大生活广场"}},{"type":"wiper_front","params":{"mode":"low"}}],"reply":"好的"}
            ```
        """.trimIndent()

        val parsed = VoiceActionParser.parseLlmOutput(raw, matcher)
        assertNotNull(parsed)
        assertEquals(2, parsed!!.actions.size)
        assertEquals("navigate", parsed.actions[0].type)
        assertEquals("远大城市广场", parsed.actions[0].params["destination"])
        assertEquals(true, parsed.actions[0].params["corrected"])
        assertEquals(31.1, (parsed.actions[0].params["lat"] as Number).toDouble(), 0.001)
    }

    @Test
    fun executorRespectsDryRunAndSendsExpectedSignalsInLiveMode() {
        val transport = FakeTransport(connected = true)
        val nav = FakeNavigator()
        val executor = VoiceVehicleExecutor(transport, nav, interActionDelayMs = 0L)

        val actions = listOf(
            VoiceAction("wiper_front", mapOf("mode" to "low")),
            VoiceAction("mirror_heat", mapOf("on" to true)),
            VoiceAction("fog_light_rear", mapOf("on" to true)),
            VoiceAction("navigate", mapOf("destination" to "远大城市广场", "lat" to 31.1, "lon" to 121.2)),
        )

        val dryRes = executor.executeBatch(actions, dryRun = true)
        assertTrue(dryRes.all { it.ok && it.dryRun })
        assertTrue(transport.intCalls.isEmpty())
        assertTrue(nav.launches.isEmpty())

        val liveRes = executor.executeBatch(actions, dryRun = false)
        assertTrue(liveRes.all { it.ok && !it.dryRun })
        assertEquals(
            listOf(
                Triple(VoiceVehicleExecutor.SIG_WIPER_FRONT, 0, 2),
                Triple(VoiceVehicleExecutor.SIG_HVAC_DEFROSTER, 2, 2),
                Triple(VoiceVehicleExecutor.SIG_REAR_FOG_LIGHT, 0, 2),
            ),
            transport.intCalls,
        )
        assertEquals(1, nav.launches.size)
        assertEquals("远大城市广场", nav.launches[0].first)
    }
}
