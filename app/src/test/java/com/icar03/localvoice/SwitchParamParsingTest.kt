package com.icar03.localvoice

import com.icar03.localvoice.car.VirtualCarTransport
import com.icar03.localvoice.car.VoiceVehicleExecutor
import com.icar03.localvoice.model.VoiceAction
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

class SwitchParamParsingTest {

    private class FakeTransport(
        var gear: Int = VoiceVehicleExecutor.GEAR_P,
        var rearWiperState: Int = VoiceVehicleExecutor.VAL_OFF,
        var throwOnRearWiperRead: Boolean = false,
    ) : VirtualCarTransport {
        val intCalls = mutableListOf<Triple<Int, Int, Int>>()
        override fun isConnected(): Boolean = true
        override fun getInt(signalId: Int, area: Int): Int = when (signalId) {
            VoiceVehicleExecutor.SIG_GEAR -> gear
            VoiceVehicleExecutor.SIG_WIPER_REAR -> {
                if (throwOnRearWiperRead) throw IllegalStateException("readback unavailable")
                rearWiperState
            }
            else -> 0
        }
        override fun getFloat(signalId: Int, area: Int): Float = 0f
        override fun sendInt(signalId: Int, area: Int, value: Int) {
            intCalls.add(Triple(signalId, area, value))
        }
        override fun sendFloat(signalId: Int, area: Int, value: Float) {}
    }

    @Test
    fun rearWiperOffTogglesWithPulseWhenCurrentlyOn() {
        val offCases = listOf(
            mapOf("on" to false),
            mapOf("on" to "false"),
            mapOf("on" to 0),
            mapOf("mode" to "off"),
            mapOf("action" to "close"),
            mapOf("state" to "off"),
            mapOf("level" to 0),
        )
        for (params in offCases) {
            val transport = FakeTransport(rearWiperState = VoiceVehicleExecutor.VAL_ACTIVE)
            val exec = VoiceVehicleExecutor(transport, interActionDelayMs = 0L)
            val res = exec.executeSingle(VoiceAction("wiper_rear", params), dryRun = false)
            assertTrue("Expected success for $params", res.ok)
            assertTrue("Expected 后雨刮(关) for $params, got ${res.message}", res.message.contains("后雨刮(关)"))
            assertEquals(
                "Expected toggle pulse sig=609 val=2 for $params",
                listOf(Triple(VoiceVehicleExecutor.SIG_WIPER_REAR, 0, VoiceVehicleExecutor.VAL_ACTIVE)),
                transport.intCalls,
            )
        }
    }

    @Test
    fun rearWiperOnTogglesWithPulseWhenCurrentlyOff() {
        val onCases = listOf(
            mapOf("on" to true),
            mapOf("mode" to "low"),
            emptyMap(),
        )
        for (params in onCases) {
            val transport = FakeTransport(rearWiperState = VoiceVehicleExecutor.VAL_OFF)
            val exec = VoiceVehicleExecutor(transport, interActionDelayMs = 0L)
            val res = exec.executeSingle(VoiceAction("wiper_rear", params), dryRun = false)
            assertTrue("Expected success for $params", res.ok)
            assertTrue("Expected 后雨刮(开) for $params, got ${res.message}", res.message.contains("后雨刮(开)"))
            assertEquals(
                "Expected toggle pulse sig=609 val=2 for $params",
                listOf(Triple(VoiceVehicleExecutor.SIG_WIPER_REAR, 0, VoiceVehicleExecutor.VAL_ACTIVE)),
                transport.intCalls,
            )
        }
    }

    @Test
    fun rearWiperIsIdempotentWhenAlreadyInDesiredStateAndPulsesWhenReadbackUnavailable() {
        // Already OFF + OFF -> 0 writes
        val offTransport = FakeTransport(rearWiperState = VoiceVehicleExecutor.VAL_OFF)
        val offRes = VoiceVehicleExecutor(offTransport, interActionDelayMs = 0L)
            .executeSingle(VoiceAction("wiper_rear", mapOf("on" to false)), dryRun = false)
        assertTrue(offRes.ok)
        assertTrue("Expected 后雨刮已处于关闭状态, got ${offRes.message}", offRes.message.contains("后雨刮已处于关闭状态"))
        assertTrue("Expected 0 CAN writes when already OFF", offTransport.intCalls.isEmpty())

        // Already ON + ON -> 0 writes
        val onTransport = FakeTransport(rearWiperState = VoiceVehicleExecutor.VAL_ACTIVE)
        val onRes = VoiceVehicleExecutor(onTransport, interActionDelayMs = 0L)
            .executeSingle(VoiceAction("wiper_rear", mapOf("on" to true)), dryRun = false)
        assertTrue(onRes.ok)
        assertTrue("Expected 后雨刮已处于开启状态, got ${onRes.message}", onRes.message.contains("后雨刮已处于开启状态"))
        assertTrue("Expected 0 CAN writes when already ON", onTransport.intCalls.isEmpty())

        // Readback throws + OFF -> sends pulse val=2
        val throwTransport = FakeTransport(throwOnRearWiperRead = true)
        val throwRes = VoiceVehicleExecutor(throwTransport, interActionDelayMs = 0L)
            .executeSingle(VoiceAction("wiper_rear", mapOf("on" to false)), dryRun = false)
        assertTrue(throwRes.ok)
        assertTrue(throwRes.message.contains("后雨刮(关)"))
        assertEquals(
            listOf(Triple(VoiceVehicleExecutor.SIG_WIPER_REAR, 0, VoiceVehicleExecutor.VAL_ACTIVE)),
            throwTransport.intCalls,
        )

        // Readback returns 0 (unknown) + OFF -> sends pulse val=2
        val zeroTransport = FakeTransport(rearWiperState = 0)
        val zeroRes = VoiceVehicleExecutor(zeroTransport, interActionDelayMs = 0L)
            .executeSingle(VoiceAction("wiper_rear", mapOf("mode" to "off")), dryRun = false)
        assertTrue(zeroRes.ok)
        assertTrue(zeroRes.message.contains("后雨刮(关)"))
        assertEquals(
            listOf(Triple(VoiceVehicleExecutor.SIG_WIPER_REAR, 0, VoiceVehicleExecutor.VAL_ACTIVE)),
            zeroTransport.intCalls,
        )
    }

    @Test
    fun frontWiperRespectsOnFalseAndOffActionState() {
        val cases = listOf(
            mapOf("on" to false),
            mapOf("action" to "off"),
            mapOf("action" to "close"),
            mapOf("state" to "stop"),
        )
        for (params in cases) {
            val transport = FakeTransport()
            val exec = VoiceVehicleExecutor(transport, interActionDelayMs = 0L)
            val res = exec.executeSingle(VoiceAction("wiper_front", params), dryRun = false)
            assertTrue("Expected success for $params", res.ok)
            assertTrue("Expected 前雨刮(off) for $params, got ${res.message}", res.message.contains("前雨刮(off)"))
            assertEquals(
                listOf(Triple(VoiceVehicleExecutor.SIG_WIPER_FRONT, 0, 1)),
                transport.intCalls,
            )
        }
    }

    @Test
    fun commonBooleanSwitchesAcceptModeActionAndStringOnOff() {
        val targets = listOf(
            Triple("mirror_heat", VoiceVehicleExecutor.SIG_HVAC_DEFROSTER, VoiceVehicleExecutor.AREA_DEFROST_REAR),
            Triple("fog_light_rear", VoiceVehicleExecutor.SIG_REAR_FOG_LIGHT, VoiceVehicleExecutor.AREA_GLOBAL),
            Triple("hvac_power", VoiceVehicleExecutor.SIG_HVAC_POWER_ON, VoiceVehicleExecutor.AREA_GLOBAL),
        )
        val offParams = listOf(
            mapOf("mode" to "off"),
            mapOf("action" to "close"),
            mapOf("on" to "false"),
        )
        for ((type, sig, area) in targets) {
            for (params in offParams) {
                val transport = FakeTransport()
                val exec = VoiceVehicleExecutor(transport, interActionDelayMs = 0L)
                val res = exec.executeSingle(VoiceAction(type, params), dryRun = false)
                assertTrue("Expected success for $type $params", res.ok)
                assertEquals(
                    "Expected ($sig,$area,1) for $type $params",
                    listOf(Triple(sig, area, VoiceVehicleExecutor.VAL_OFF)),
                    transport.intCalls,
                )
            }
        }
    }

    @Test
    fun mirrorFoldParsesUnfoldOpenAndFold() {
        val unfoldCases = listOf(
            mapOf("fold" to "false"),
            mapOf("action" to "unfold"),
            mapOf("action" to "open"),
        )
        for (params in unfoldCases) {
            val transport = FakeTransport()
            val exec = VoiceVehicleExecutor(transport, interActionDelayMs = 0L)
            val res = exec.executeSingle(VoiceAction("mirror_fold", params), dryRun = false)
            assertTrue(res.ok)
            assertTrue("Expected 展开 for $params, got ${res.message}", res.message.contains("展开"))
            assertEquals(listOf(Triple(VoiceVehicleExecutor.SIG_MIRROR_FOLD, 0, 1)), transport.intCalls)
        }

        val transport = FakeTransport()
        val exec = VoiceVehicleExecutor(transport, interActionDelayMs = 0L)
        val res = exec.executeSingle(VoiceAction("mirror_fold", mapOf("fold" to true)), dryRun = false)
        assertTrue(res.ok)
        assertTrue(res.message.contains("折叠"))
        assertEquals(listOf(Triple(VoiceVehicleExecutor.SIG_MIRROR_FOLD, 0, 2)), transport.intCalls)
    }

    @Test
    fun doorLockUnlockTriggersConfirmationAndNonParkGuard() {
        val unlockCases = listOf(
            mapOf("lock" to "false"),
            mapOf("action" to "unlock"),
            mapOf("action" to "open"),
        )
        for (params in unlockCases) {
            val action = VoiceAction("door_lock", params)
            assertNotNull("Expected confirmation for door_lock $params", VoiceVehicleExecutor.needsConfirmation(action))

            // Non-P gear must block unlock
            val dTransport = FakeTransport(gear = VoiceVehicleExecutor.GEAR_D)
            val dExec = VoiceVehicleExecutor(dTransport, interActionDelayMs = 0L, safetyGuardProvider = { true })
            val blocked = dExec.executeSingle(action, dryRun = false)
            assertFalse("Expected block in D gear for $params", blocked.ok)
            assertTrue(blocked.message.contains("非 P 挡"))
            assertTrue(dTransport.intCalls.isEmpty())

            // P gear must send val=2 (解锁)
            val pTransport = FakeTransport(gear = VoiceVehicleExecutor.GEAR_P)
            val pExec = VoiceVehicleExecutor(pTransport, interActionDelayMs = 0L, safetyGuardProvider = { true })
            val unlocked = pExec.executeSingle(action, dryRun = false)
            assertTrue(unlocked.ok)
            assertTrue(unlocked.message.contains("解锁"))
            assertEquals(listOf(Triple(VoiceVehicleExecutor.SIG_DOOR_LOCK_REQ, 0, 2)), pTransport.intCalls)
        }

        // Locking should not require confirmation
        assertNull(VoiceVehicleExecutor.needsConfirmation(VoiceAction("door_lock", mapOf("lock" to true))))
        assertNull(VoiceVehicleExecutor.needsConfirmation(VoiceAction("wiper_maint", mapOf("mode" to "off"))))
        assertNull(VoiceVehicleExecutor.needsConfirmation(VoiceAction("car_wash_mode", mapOf("action" to "close"))))
        assertNull(VoiceVehicleExecutor.needsConfirmation(VoiceAction("camping_mode", mapOf("on" to "false"))))
        assertNull(VoiceVehicleExecutor.needsConfirmation(VoiceAction("pet_mode", mapOf("state" to "off"))))
    }

    @Test
    fun mcpBatchControlTurnsOffRearWiperWhenLlmSendsModeOff() {
        val transport = FakeTransport(rearWiperState = VoiceVehicleExecutor.VAL_ACTIVE)
        val mcp = XiaozhiMcpServer(
            executor = VoiceVehicleExecutor(transport, interActionDelayMs = 0L),
            poiMatcher = PoiMatcher(),
            isDryRunProvider = { false },
        )
        val req = JSONObject()
            .put("type", "mcp")
            .put(
                "payload",
                JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("id", 99)
                    .put("method", "tools/call")
                    .put(
                        "params",
                        JSONObject()
                            .put("name", "self.car.batch_control")
                            .put(
                                "arguments",
                                JSONObject().put(
                                    "actions",
                                    JSONArray().put(
                                        JSONObject().put("type", "wiper_rear").put("mode", "off")
                                    )
                                )
                            )
                    )
            )
        val resp = JSONObject(mcp.handleMcpMessage(req)!!)
        val result = resp.getJSONObject("payload").getJSONObject("result")
        assertFalse(result.getBoolean("isError"))
        val text = result.getJSONArray("content").getJSONObject(0).getString("text")
        assertTrue("Expected 后雨刮(关) in MCP result, got $text", text.contains("后雨刮(关)"))
        assertEquals(
            listOf(Triple(VoiceVehicleExecutor.SIG_WIPER_REAR, 0, VoiceVehicleExecutor.VAL_ACTIVE)),
            transport.intCalls,
        )
    }
}
