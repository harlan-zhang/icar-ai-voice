package com.icar03.localvoice

import com.icar03.localvoice.car.OemSpeechSuppressor
import com.icar03.localvoice.car.SteeringWheelKeyDetector
import org.junit.Assert.*
import org.junit.Test

class OemSpeechSuppressorTest {
    private val state = OemSpeechSuppressor()

    @Test fun suppressesNewDialogsThroughTheInclusiveDeadlineOnly() {
        assertNull(state.armSuppression(100))
        assertEquals(1700L, state.suppressUntilMs)
        assertTrue(state.onDialogStart("short", 110))
        assertEquals("short", state.activeDialogId)
        assertTrue(state.onDialogStart("late", 1700))
        assertFalse(state.onDialogStart("normal", 1701))
        assertEquals("normal", state.activeDialogId)
    }

    @Test fun ordinaryWakeIsOnlyRecordedUntilTakeover() {
        assertFalse(state.onDialogStart("normal", 0))
        assertEquals("normal", state.armSuppression(120, isAwake = true))
        assertEquals("normal", state.armSuppression(220))
    }

    @Test fun awakeWithoutAnIdUsesTheEmptyStringAndIdleReturnsNull() {
        assertEquals("", state.armSuppression(100, isAwake = true))
        assertNull(state.armSuppression(200, isAwake = false))
    }

    @Test fun staleEndCannotClearANewerDialogAndEmptyEndAlwaysClears() {
        state.onDialogStart("old", 100)
        state.onDialogStart("new", 150)
        state.onDialogEnd("old")
        assertEquals("new", state.activeDialogId)
        state.onDialogEnd("new")
        assertNull(state.activeDialogId)
        assertNull(state.armSuppression(200))
        state.onDialogStart("last", 300)
        state.onDialogEnd("")
        assertNull(state.activeDialogId)
        assertFalse(state.onDialogStart("wake-word", 1801))
    }

    @Test fun overlappingWindowsCanExtendButNeverShortenSuppression() {
        state.armSuppression(100, windowMs = 500)
        state.armSuppression(150, windowMs = 50)
        assertEquals(600L, state.suppressUntilMs)
        state.armSuppression(300, windowMs = 700)
        assertTrue(state.isSuppressing(1000))
        assertFalse(state.isSuppressing(1001))
    }

    @Test fun defaultLongHoldDoesNotArmSuppressionButShortReleaseDoes() {
        var now = 0L
        val keys = SteeringWheelKeyDetector(onTakeover = { _, _ -> state.armSuppression(now) })
        keys.onKeyEdge(true, 582, 100)
        now = 750
        keys.onKeyEdge(false, 582, now)
        assertFalse(state.onDialogStart("long-hold", now + 10))
        state.onDialogEnd("long-hold")
        keys.onKeyEdge(true, 582, 2000)
        now = 2040
        keys.onKeyEdge(false, 582, now)
        assertTrue(state.onDialogStart("short-tap", now + 10))
    }
}
