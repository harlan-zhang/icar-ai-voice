package com.icar03.localvoice

import com.icar03.localvoice.ui.DialState
import com.icar03.localvoice.ui.AppTheme
import com.icar03.localvoice.ui.dialRadius
import com.icar03.localvoice.ui.dialState
import com.icar03.localvoice.xiaozhi.ConnectionPhase
import com.icar03.localvoice.xiaozhi.ConnectionSnapshot
import com.icar03.localvoice.xiaozhi.XiaozhiState
import kotlin.math.pow
import kotlin.math.min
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
        assertEquals(0xFF4CD7FF.toInt(), DialState.IDLE.key)
        assertEquals(0xFF20F2DF.toInt(), DialState.LISTENING.key)
        assertEquals(0xFF616FF8.toInt(), DialState.SPEAKING.edge)
        assertEquals(0xFFD2F5FF.toInt(), DialState.UNBOUND.key)
        assertEquals(4, DialState.entries.map { it.key }.distinct().size)
    }

    @Test fun fullAmplitudeRibbonsAndFloorFitNarrowAndShortStages() {
        for ((width, height) in listOf(508 to 345, 310 to 154, 192 to 300, 320 to 90)) {
            val radius = dialRadius(width, height)
            val scale = radius / 106f
            assertTrue(radius > 0)
            assertEquals(min(width, height).toFloat(), 304f * scale, .001f)
            val maxWave = 120 + 7 * 2 + 10 + 6 + .6f
            assertTrue(scale * maxWave <= min(width, height) / 2f)
            assertTrue(scale * (251 + 22 - 152) < height / 2f)
        }
        assertEquals(106f, dialRadius(304, 304), 0f)
    }

    @Test fun compactOverlayEnlargesOnlyTheLensWithoutClippingWaves() {
        for (size in listOf(48, 54, 68, 84, 100, 104)) {
            val radius = dialRadius(size + 8, size, overlayMode = true)
            assertEquals(size * .36f, radius, .001f)
            val fieldScale = dialRadius(size, size) / 106f
            assertTrue(radius > 106f * fieldScale)
            assertTrue(radius < 123f * fieldScale)
            assertTrue(150.6f * fieldScale < size / 2f)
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
        fun contrast(a: Int, b: Int): Double {
            val x = luminance(a) + .05
            val y = luminance(b) + .05
            return maxOf(x, y) / minOf(x, y)
        }
        for (palette in listOf(AppTheme.day, AppTheme.night)) with(palette) {
            for (surface in listOf(canvas, rail, card, secondary, selected, wash)) {
                assertTrue(contrast(ink, surface) >= 7)
                assertTrue(contrast(muted, surface) >= 4)
            }
            assertTrue(contrast(muted, card) >= 4.5)
            assertTrue(contrast(action, selected) >= 4.5)
            assertTrue(contrast(success, mint) >= 4.5)
            assertTrue(contrast(danger, rose) >= 4.5)
            assertTrue(contrast(from, onAction) >= 4)
            assertTrue(contrast(to, onAction) >= 4.5)
        }
    }
}
