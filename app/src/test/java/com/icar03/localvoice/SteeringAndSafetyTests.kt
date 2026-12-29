package com.icar03.localvoice

import com.icar03.localvoice.car.CherySoftConfigDecoder
import com.icar03.localvoice.car.SteeringTriggerMode
import com.icar03.localvoice.car.SteeringTriggerReason
import com.icar03.localvoice.car.SteeringWheelKeyDetector
import com.icar03.localvoice.car.VirtualCarTransport
import com.icar03.localvoice.car.VoiceVehicleExecutor
import com.icar03.localvoice.model.VoiceAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SteeringAndSafetyTests {

    private class GearFakeTransport(var gear: Int) : VirtualCarTransport {
        val writes = mutableListOf<Triple<Int, Int, Int>>()
        override fun isConnected(): Boolean = true
        override fun getInt(signalId: Int, area: Int): Int = if (signalId == VoiceVehicleExecutor.SIG_GEAR) gear else 0
        override fun getFloat(signalId: Int, area: Int): Float = 0f
        override fun sendInt(signalId: Int, area: Int, value: Int) {
            writes.add(Triple(signalId, area, value))
        }
        override fun sendFloat(signalId: Int, area: Int, value: Float) {}
    }

    @Test
    fun singleShortPressDoesNotTriggerTakeover() {
        val triggers = mutableListOf<SteeringTriggerReason>()
        val detector = SteeringWheelKeyDetector(onTakeover = { r, _ -> triggers.add(r) })
        detector.triggerMode = SteeringTriggerMode.DOUBLE_OR_LONG

        detector.onKeyEdge(true, 231, 1000L)
        detector.onKeyEdge(false, 231, 1150L)

        assertTrue("Single short press must pass through", triggers.isEmpty())
    }

    @Test
    fun doubleClickTriggersTakeover() {
        val triggers = mutableListOf<Pair<SteeringTriggerReason, Int>>()
        val detector = SteeringWheelKeyDetector(onTakeover = { r, k -> triggers.add(r to k) })
        detector.triggerMode = SteeringTriggerMode.DOUBLE_OR_LONG

        detector.onKeyEdge(true, 231, 1000L)
        detector.onKeyEdge(false, 231, 1120L)
        detector.onKeyEdge(true, 231, 1380L)
        detector.onKeyEdge(false, 231, 1480L)

        assertEquals(listOf(SteeringTriggerReason.DOUBLE_CLICK to 231), triggers)
    }

    @Test
    fun longPressTriggersTakeover() {
        val triggers = mutableListOf<SteeringTriggerReason>()
        val detector = SteeringWheelKeyDetector(onTakeover = { r, _ -> triggers.add(r) })
        detector.triggerMode = SteeringTriggerMode.DOUBLE_OR_LONG

        detector.onKeyEdge(true, 231, 2000L)
        detector.onKeyEdge(false, 231, 2750L)

        assertEquals(listOf(SteeringTriggerReason.LONG_PRESS), triggers)
    }

    @Test
    fun dualSourceEventsWithin45MsAreDeduplicated() {
        val triggers = mutableListOf<SteeringTriggerReason>()
        val detector = SteeringWheelKeyDetector(onTakeover = { r, _ -> triggers.add(r) })
        detector.triggerMode = SteeringTriggerMode.DOUBLE_OR_LONG

        // Same physical single press arriving from both CAN #551 and AccessibilityService 15ms apart
        detector.onKeyEdge(true, 231, 3000L)
        detector.onKeyEdge(true, 231, 3015L)
        detector.onKeyEdge(false, 231, 3120L)
        detector.onKeyEdge(false, 231, 3135L)

        assertTrue("Deduplicated single tap must not false-trigger double click", triggers.isEmpty())
    }

    @Test
    fun learningModeCapturesCustomKeyCodeForBothGestures() {
        val triggers = mutableListOf<Pair<SteeringTriggerReason, Int>>()
        val learned = mutableListOf<Int>()
        val detector = SteeringWheelKeyDetector(
            onTakeover = { r, k -> triggers.add(r to k) },
            onKeyLearned = { learned.add(it) },
        )

        detector.triggerMode = SteeringTriggerMode.DOUBLE_OR_LONG
        detector.startLearning()
        detector.onKeyEdge(true, 502, 100L)
        detector.onKeyEdge(false, 502, 200L)
        assertEquals(listOf(502), learned)
        assertEquals(502, detector.learnedKeyCode)

        // Now double click custom key 502
        detector.onKeyEdge(true, 502, 2000L)
        detector.onKeyEdge(false, 502, 2100L)
        detector.onKeyEdge(true, 502, 2300L)
        detector.onKeyEdge(false, 502, 2400L)
        assertEquals(listOf(SteeringTriggerReason.DOUBLE_CLICK to 502), triggers)
    }

    @Test
    fun safetyGuardBlocksDoorUnlockInNonParkGearsAndAllowsInPark() {
        for (gear in listOf(VoiceVehicleExecutor.GEAR_D, VoiceVehicleExecutor.GEAR_R, VoiceVehicleExecutor.GEAR_N)) {
            val transport = GearFakeTransport(gear)
            val exec = VoiceVehicleExecutor(transport, safetyGuardProvider = { true })
            val res = exec.executeSingle(VoiceAction("door_lock", mapOf("lock" to false)), dryRun = false)
            assertFalse("Door unlock must be blocked in gear=$gear", res.ok)
            assertTrue("No CAN write should occur in gear=$gear", transport.writes.isEmpty())
            assertTrue(res.message.contains("非 P 挡"))
        }

        // Locking doors in D gear must still be allowed
        val dTransport = GearFakeTransport(VoiceVehicleExecutor.GEAR_D)
        val dExec = VoiceVehicleExecutor(dTransport, safetyGuardProvider = { true })
        val lockRes = dExec.executeSingle(VoiceAction("door_lock", mapOf("lock" to true)), dryRun = false)
        assertTrue(lockRes.ok)
        assertEquals(listOf(Triple(VoiceVehicleExecutor.SIG_DOOR_LOCK_REQ, 0, 1)), dTransport.writes)

        // Unlocking in P gear (11) must succeed
        val pTransport = GearFakeTransport(VoiceVehicleExecutor.GEAR_P)
        val pExec = VoiceVehicleExecutor(pTransport, safetyGuardProvider = { true })
        val unlockRes = pExec.executeSingle(VoiceAction("door_lock", mapOf("lock" to false)), dryRun = false)
        assertTrue(unlockRes.ok)
        assertEquals(listOf(Triple(VoiceVehicleExecutor.SIG_DOOR_LOCK_REQ, 0, 2)), pTransport.writes)
    }

    @Test
    fun conversationModeFromCodeMapsAllThreeModesAndDefaultsSafely() {
        assertEquals(ConversationMode.SINGLE_TURN, ConversationMode.fromCode(0))
        assertEquals(ConversationMode.CONTINUOUS_AUTO_LEAVE, ConversationMode.fromCode(1))
        assertEquals(ConversationMode.UNLIMITED_CHAT, ConversationMode.fromCode(2))
        assertEquals(ConversationMode.CONTINUOUS_AUTO_LEAVE, ConversationMode.fromCode(99))
        assertEquals(ConversationMode.CONTINUOUS_AUTO_LEAVE, ConversationMode.fromCode(-1))
    }

    @Test
    fun decodesRealIcar03S56FactoryConfigCodeAccurately() {
        val decoded = CherySoftConfigDecoder.decode(
            projectNameRaw = "S56_HQX",
            configHex = "000120a701030005011900204600000301030c001d00810004640200001f3c58a41d3caad84e42f042e6ff49f0",
            suppleHex = "50220bf1eb575f92d9130c",
        )
        assertNotNull(decoded)
        val caps = decoded!!.capabilities
        assertFalse("Real car has NO front fog light", caps.frontFogLight)
        assertFalse("Real car has NO driver seat heat", caps.driverSeatHeat)
        assertFalse("Real car has NO passenger seat heat", caps.passengerSeatHeat)
        assertFalse("Real car has NO seat vent", caps.driverSeatVent)
        assertFalse("Real car has NO electric liftgate", caps.tailgate)
        assertTrue("Real car HAS rear fog light", caps.rearFogLight)
        assertTrue("Real car HAS rear wiper", caps.rearWiper)
        assertTrue("Real car HAS mirror heat", caps.mirrorHeat)
        assertTrue("Real car HAS mirror auto-fold", caps.mirrorFold)
        assertTrue("Real car HAS wireless charging", caps.wirelessCharge)
        assertTrue("Real car HAS ambient light", caps.ambientLight)
        assertTrue("Real car HAS 360 AVM", caps.avm360)
        assertTrue("Real car HAS panoramic sunroof", caps.sunroof)
        assertTrue(decoded.modelSummary.contains("iCAR 03"))
        assertTrue(decoded.modelSummary.contains("纯电四驱"))
        assertTrue(decoded.modelSummary.contains("472km"))
    }

    @Test
    fun verifiesOemSeatHeatAndVentCanValuesAndTailgateParkGuard() {
        val dTransport = GearFakeTransport(VoiceVehicleExecutor.GEAR_D)
        val execD = VoiceVehicleExecutor(dTransport, safetyGuardProvider = { true })
        // Tailgate must be blocked in D gear
        val tgBlocked = execD.executeSingle(VoiceAction("tailgate", mapOf("action" to "open")), dryRun = false)
        assertFalse(tgBlocked.ok)
        assertTrue(tgBlocked.message.contains("非 P 挡"))

        // Seat heat (5/6/7) vs Seat vent (2/3/4) per OEM virtual_data.xml
        val pTransport = GearFakeTransport(VoiceVehicleExecutor.GEAR_P)
        val execP = VoiceVehicleExecutor(pTransport, safetyGuardProvider = { true })
        execP.executeSingle(VoiceAction("seat_vent", mapOf("seat" to "driver", "level" to 2)), dryRun = false)
        execP.executeSingle(VoiceAction("seat_heat", mapOf("seat" to "driver", "level" to 2)), dryRun = false)
        assertEquals(
            listOf(
                Triple(VoiceVehicleExecutor.SIG_SEAT_DRIVER_CLIMATE, 0, 3), // vent 2 = 3
                Triple(VoiceVehicleExecutor.SIG_SEAT_DRIVER_CLIMATE, 0, 6), // heat 2 = 6
            ),
            pTransport.writes,
        )
    }
}
