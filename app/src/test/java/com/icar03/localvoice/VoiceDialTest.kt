package com.icar03.localvoice

import com.icar03.localvoice.ui.DialState
import com.icar03.localvoice.ui.Ink
import com.icar03.localvoice.ui.dialRadius
import com.icar03.localvoice.ui.dialState
import com.icar03.localvoice.xiaozhi.ConnectionPhase
import com.icar03.localvoice.xiaozhi.ConnectionSnapshot
import com.icar03.localvoice.xiaozhi.XiaozhiState
import kotlin.math.pow
import org.junit.Assert.*
import org.junit.Test

class VoiceDialTest {
    @Test fun onlyOnlineSessionCanShowListeningOrSpeaking() {
        val online = ConnectionSnapshot(ConnectionPhase.ONLINE)
        assertEquals(DialState.IDLE, online.copy(sessionState = XiaozhiState.IDLE).dialState)
        assertEquals(DialState.LISTENING, online.copy(sessionState = XiaozhiState.LISTENING).dialState)
        assertEquals(DialState.SPEAKING, online.copy(sessionState = XiaozhiState.SPEAKING).dialState)
        for (phase in listOf(ConnectionPhase.READY, ConnectionPhase.CONNECTING, ConnectionPhase.OFFLINE_FALLBACK)) {
            assertEquals(DialState.IDLE, ConnectionSnapshot(phase, XiaozhiState.LISTENING).dialState)
        }
        for (phase in listOf(ConnectionPhase.UNBOUND, ConnectionPhase.ACTIVATING)) {
            assertEquals(DialState.UNBOUND, ConnectionSnapshot(phase, XiaozhiState.SPEAKING).dialState)
        }
    }

    @Test fun dialStateIsIndependentFromItsHighlightColor() {
        assertEquals(Ink.mint, DialState.IDLE.key)
        assertEquals(Ink.mint, DialState.LISTENING.key)
        assertEquals(Ink.rose, DialState.LISTENING.edge)
        assertEquals(Ink.amber, DialState.SPEAKING.key)
        assertEquals(0xFF908CFF.toInt(), DialState.SPEAKING.edge)
        assertEquals(Ink.muted, DialState.UNBOUND.key)
    }

    @Test fun fullAmplitudeRibbonsAndFloorFitNarrowAndShortStages() {
        for ((width, height) in listOf(508 to 345, 310 to 154, 192 to 300, 320 to 90)) {
            val radius = dialRadius(width, height)
            val maxRadius = 1 + (.36 + .09) * 23 / 24 + .11 + .072
            assertTrue(radius > 0)
            assertTrue(radius * maxRadius * (1 + .36 * 23 / 24) <= width / 2.0)
            assertTrue(radius * maxOf(1.62, maxRadius, 1.335 + .145 * 1.18) <= height / 2.0)
        }
    }

    @Test fun accentAndBodyTextRemainLegibleAtBothGradientEnds() {
        fun luminance(color: Int): Double {
            fun linear(shift: Int): Double {
                val c = ((color ushr shift) and 255) / 255.0
                return if (c <= .04045) c / 12.92 else ((c + .055) / 1.055).pow(2.4)
            }
            return .2126 * linear(16) + .7152 * linear(8) + .0722 * linear(0)
        }
        fun checkContrast(light: Int, dark: Int) {
            assertTrue((luminance(light) + .05) / (luminance(dark) + .05) >= 4.5)
        }
        for (color in listOf(Ink.mint, Ink.blue, Ink.amber)) checkContrast(color, Ink.onAccent)
        for (surface in listOf(Ink.canvas, Ink.rail, Ink.panel, Ink.key, 0xFF2C445F.toInt())) {
            checkContrast(Ink.primary, surface)
            checkContrast(Ink.muted, surface)
        }
        for (surface in listOf(Ink.active, 0xFF21516B.toInt())) {
            checkContrast(Ink.mint, surface)
            checkContrast(Ink.primary, surface)
        }
    }
}
