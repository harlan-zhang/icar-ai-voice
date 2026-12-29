package com.icar03.localvoice

import com.icar03.localvoice.car.*
import com.icar03.localvoice.car.SteeringKeySource.*
import com.icar03.localvoice.car.SteeringTriggerReason.*
import org.junit.Assert.*
import org.junit.Test

class SteeringKeyTest {
    private val triggers = mutableListOf<SteeringTriggerReason>()
    private val learned = mutableListOf<Int>()
    private val detector = SteeringWheelKeyDetector(
        onTakeover = { reason, _ -> triggers.add(reason) },
        onKeyLearned = { learned.add(it) },
    )

    private fun can(state: Int, time: Long) =
        detector.onInput(requireNotNull(parseHwKeyInput(listOf(582, state))), CAN, time)

    @Test fun cheryReportsKeyThenState() {
        for ((value, state) in listOf(1 to HwKeyState.PRESS, 0 to HwKeyState.RELEASE,
            2 to HwKeyState.SHORT_PRESS, 3 to HwKeyState.LONG_PRESS)) {
            assertEquals(HwKeyEdge(582, state), parseHwKeyInput(listOf(582, value)))
        }
    }

    @Test fun aaosReportsActionThenKeyAndMalformedSignalsAreIgnored() {
        assertEquals(HwKeyEdge(231, HwKeyState.PRESS), parseHwKeyInput(listOf(0, 231)))
        assertEquals(HwKeyEdge(231, HwKeyState.RELEASE), parseHwKeyInput(listOf(1L, 231, 0)))
        for (values in listOf(emptyList(), listOf(null, 1), listOf(582), listOf(582, 4),
            listOf(0, 0), listOf(-1, 1), listOf(582.5, 1), listOf(582, Double.NaN))) {
            assertNull(parseHwKeyInput(values))
        }
    }

    @Test fun singleTakesOverImmediatelyAndConsumesRepeatsAndReleaseEvenDuringCooldown() {
        detector.triggerMode = SteeringTriggerMode.SINGLE_TAKEOVER
        assertFalse(detector.onKeyEdge(true, 24, 10))
        assertTrue(detector.onKeyEdge(true, 231, 20, ACCESSIBILITY))
        assertEquals(listOf(SINGLE_PRESS), triggers)
        assertTrue(can(1, 35))
        assertTrue(detector.onKeyEdge(true, 231, 45))
        assertTrue(can(0, 80))
        assertTrue(detector.onKeyEdge(false, 231, 95, ACCESSIBILITY))
        assertTrue(can(1, 350))
        assertTrue(can(0, 400))
        assertEquals(listOf(SINGLE_PRESS), triggers)
        assertTrue(can(1, 1220))
        assertEquals(listOf(SINGLE_PRESS, SINGLE_PRESS), triggers)
    }

    @Test fun twoReportsOfOneShortTapDoNotStealOemSinglePress() {
        assertFalse(can(1, 1000))
        assertFalse(can(0, 1040))
        assertFalse(can(2, 1050))
        assertFalse(detector.onKeyEdge(true, 231, 1080, ACCESSIBILITY))
        assertFalse(detector.onKeyEdge(true, 231, 1082, ACTIVITY))
        assertFalse(detector.onKeyEdge(false, 231, 1110, ACCESSIBILITY))
        assertTrue(triggers.isEmpty())
        assertTrue(can(1, 1260))
        assertTrue(detector.onKeyEdge(true, 231, 1280, ACCESSIBILITY))
        assertTrue(can(0, 1350))
        assertEquals(listOf(DOUBLE_CLICK), triggers)
    }

    @Test fun shortSummariesAloneSupportDoubleTapAndSingleMode() {
        assertFalse(can(2, 10))
        assertTrue(can(2, 240))
        detector.triggerMode = SteeringTriggerMode.SINGLE_TAKEOVER
        assertTrue(can(2, 1900))
        assertEquals(listOf(DOUBLE_CLICK, SINGLE_PRESS), triggers)
    }

    @Test fun directLongPressWorksWithOrWithoutRawEdges() {
        assertTrue(can(3, 10))
        assertFalse(can(1, 1500))
        assertTrue(can(3, 2020))
        assertTrue(can(0, 2050))
        assertEquals(listOf(LONG_PRESS, LONG_PRESS), triggers)
    }

    @Test fun learningConsumesBothSourcesWithoutStartingTheAssistant() {
        detector.startLearning()
        assertTrue(can(1, 10))
        assertTrue(detector.onKeyEdge(true, 231, 55, ACCESSIBILITY))
        assertTrue(can(0, 850))
        assertTrue(can(3, 870))
        assertTrue(detector.onKeyEdge(false, 231, 880, ACCESSIBILITY))
        assertFalse(detector.isLearning())
        assertEquals(listOf(582), learned)
        assertTrue(detector.matchesTargetKey(231))
        assertFalse(detector.matchesTargetKey(84))
        assertTrue(triggers.isEmpty())
    }

    @Test fun foregroundCanLearnCustomKeyWhileDisabledAndRestoreAllDefaults() {
        detector.enabled = false
        detector.triggerMode = SteeringTriggerMode.SINGLE_TAKEOVER
        detector.startLearning()
        assertTrue(detector.onKeyEdge(true, 502, 20, ACTIVITY))
        assertTrue(detector.onKeyEdge(false, 502, 70, ACTIVITY))
        assertEquals(listOf(502), learned)
        assertFalse(detector.matchesTargetKey(582))
        detector.startLearning()
        detector.restoreDefaults()
        assertFalse(detector.isLearning())
        assertEquals(-1, detector.learnedKeyCode)
        assertFalse(detector.matchesTargetKey(502))
        assertTrue(listOf(582, 231, 219, 84).all(detector::matchesTargetKey))
        assertFalse(can(1, 200))
        assertFalse(can(0, 290))
        assertTrue(triggers.isEmpty())
    }

    @Test fun changingModeCancelsOldTimerAndALongPressOnlyFiresOnce() {
        var pending: Runnable? = null
        val scheduler = object : KeyTimerScheduler {
            override fun schedule(delayMs: Long, task: Runnable): Any = task.also { pending = it }
            override fun cancel(token: Any) { pending = null }
        }
        val keys = SteeringWheelKeyDetector(scheduler, onTakeover = { reason, _ -> triggers.add(reason) })
        keys.onKeyEdge(true, 582, 10, CAN)
        val old = requireNotNull(pending)
        keys.triggerMode = SteeringTriggerMode.SINGLE_TAKEOVER
        assertNull(pending)
        old.run()
        assertTrue(triggers.isEmpty())
        keys.triggerMode = SteeringTriggerMode.DOUBLE_OR_LONG
        keys.onKeyEdge(true, 582, 1000, CAN)
        requireNotNull(pending).run()
        assertTrue(keys.onDirectLongPress(582, 1700))
        assertTrue(keys.onKeyEdge(false, 231, 1720, ACCESSIBILITY))
        assertEquals(listOf(LONG_PRESS), triggers)
    }
}
