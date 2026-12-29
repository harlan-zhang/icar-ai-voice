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

    @Test fun defaultTakesOverOnlyOnReleaseAndPassesBothEdgesThrough() {
        assertEquals(SteeringTriggerMode.SHORT_TAKEOVER, detector.triggerMode)
        assertFalse(detector.onKeyEdge(true, 24, 10))
        assertFalse(can(1, 20))
        assertTrue(triggers.isEmpty())
        assertFalse(can(0, 669))
        assertEquals(listOf(SHORT_PRESS), triggers)
        assertFalse(detector.onKeyEdge(true, 231, 1200, ACCESSIBILITY))
        assertEquals(1, triggers.size)
        assertFalse(detector.onKeyEdge(false, 231, 1269, ACCESSIBILITY))
        assertEquals(listOf(SHORT_PRESS, SHORT_PRESS), triggers)
    }

    @Test fun dualSourceShortTapAndSummaryFireOnceWithSixHundredMsCooldown() {
        assertFalse(detector.onKeyEdge(true, 231, 20, ACCESSIBILITY))
        assertFalse(can(1, 35))
        assertFalse(detector.onKeyEdge(true, 231, 45, ACTIVITY))
        assertFalse(can(0, 80))
        assertFalse(can(2, 90))
        assertFalse(detector.onKeyEdge(false, 231, 95, ACCESSIBILITY))
        assertEquals(listOf(SHORT_PRESS), triggers)
        assertFalse(can(1, 500))
        assertFalse(can(0, 600))
        assertEquals(1, triggers.size)
        assertFalse(can(1, 625))
        assertFalse(can(0, 680))
        assertEquals(listOf(SHORT_PRESS, SHORT_PRESS), triggers)
    }

    @Test fun holdingForAtLeast650MsPassesThroughBothSourcesWithoutTakeover() {
        assertFalse(can(1, 100))
        assertFalse(detector.onKeyEdge(true, 231, 125, ACCESSIBILITY))
        assertFalse(can(0, 750))
        assertFalse(detector.onKeyEdge(false, 231, 800, ACCESSIBILITY))
        assertFalse(detector.onKeyEdge(true, 231, 1000, ACCESSIBILITY))
        assertFalse(detector.onKeyEdge(false, 231, 2200, ACCESSIBILITY))
        assertTrue(triggers.isEmpty())
    }

    @Test fun explicitLongSummaryEndsTheGestureEvenBeforeThresholdOrWithoutUp() {
        assertFalse(can(3, 10))
        assertFalse(can(1, 1000))
        assertFalse(can(3, 1450))
        assertFalse(can(0, 1500))
        assertFalse(detector.onKeyEdge(false, 231, 1520, ACCESSIBILITY))
        assertFalse(can(1, 2000))
        assertFalse(can(3, 2490))
        assertTrue(triggers.isEmpty())
        assertFalse(can(1, 3000))
        assertFalse(can(0, 3080))
        assertEquals(listOf(SHORT_PRESS), triggers)
    }

    @Test fun standaloneShortSummaryAndMirroredAndroidTapCountOnce() {
        assertFalse(can(2, 50))
        assertFalse(detector.onKeyEdge(true, 231, 75, ACCESSIBILITY))
        assertFalse(detector.onKeyEdge(false, 231, 125, ACCESSIBILITY))
        assertEquals(listOf(SHORT_PRESS), triggers)
    }

    @Test fun mirroredTapIsDeduplicatedIndependentlyOfCooldown() {
        val keys = SteeringWheelKeyDetector(cooldownMs = 0, onTakeover = { reason, _ -> triggers.add(reason) })
        assertFalse(keys.onKeyEdge(true, 582, 1000, CAN))
        assertFalse(keys.onKeyEdge(false, 582, 1050, CAN))
        assertFalse(keys.onInput(HwKeyEdge(582, HwKeyState.SHORT_PRESS), CAN, 1060))
        assertFalse(keys.onKeyEdge(true, 231, 1119, ACCESSIBILITY))
        assertFalse(keys.onKeyEdge(false, 231, 1160, ACCESSIBILITY))
        assertEquals(listOf(SHORT_PRESS), triggers)
    }

    @Test fun supercarBackRequiresTheVoiceWindowAndAnAwakeOrMissingService() {
        val speech = "com.tencent.supercar"
        assertNull(VoiceKeyAccessibilityService.speechWindow(speech, "com.android.settings", true) {
            error("Non-speech windows must not query the service")
        })
        assertNull(VoiceKeyAccessibilityService.speechWindow("", speech, true) { false })
        assertNull(VoiceKeyAccessibilityService.speechWindow(speech, "", true) { false })
        assertEquals(speech, VoiceKeyAccessibilityService.speechWindow("", speech, true) { true })
        assertEquals(speech, VoiceKeyAccessibilityService.speechWindow(speech, "", false) {
            error("Disconnected services cannot answer isAwake")
        })
    }

    @Test fun activeWindowOverridesStaleSpeechEventsBeforeBack() {
        val speech = "com.iflytek.cutefly.speechclient.hmi"
        assertNull(VoiceKeyAccessibilityService.speechWindow(speech, "com.android.settings"))
        assertNull(VoiceKeyAccessibilityService.speechWindow("", ""))
        assertEquals(speech, VoiceKeyAccessibilityService.speechWindow("", speech))
        assertEquals("com.iflytek.autofly.voice", VoiceKeyAccessibilityService.speechWindow("com.iflytek.autofly.voice", ""))
    }

    @Test fun twoReportsOfOneShortTapDoNotStealOemSinglePress() {
        detector.triggerMode = SteeringTriggerMode.DOUBLE_OR_LONG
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

    @Test fun shortSummariesAloneSupportDoubleTapAndShortMode() {
        detector.triggerMode = SteeringTriggerMode.DOUBLE_OR_LONG
        assertFalse(can(2, 10))
        assertTrue(can(2, 240))
        detector.triggerMode = SteeringTriggerMode.SHORT_TAKEOVER
        assertFalse(can(2, 1900))
        assertEquals(listOf(DOUBLE_CLICK, SHORT_PRESS), triggers)
    }

    @Test fun directLongPressWorksWithOrWithoutRawEdges() {
        detector.triggerMode = SteeringTriggerMode.DOUBLE_OR_LONG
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
        keys.onKeyEdge(true, 582, 0, CAN)
        assertNull(pending)
        keys.triggerMode = SteeringTriggerMode.DOUBLE_OR_LONG
        keys.onKeyEdge(true, 582, 10, CAN)
        val old = requireNotNull(pending)
        keys.triggerMode = SteeringTriggerMode.SHORT_TAKEOVER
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
