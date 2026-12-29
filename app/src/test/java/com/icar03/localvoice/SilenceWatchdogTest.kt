package com.icar03.localvoice

import com.icar03.localvoice.xiaozhi.SilenceWatchdog
import com.icar03.localvoice.xiaozhi.SilenceWatchdog.Turn
import org.junit.Assert.*
import org.junit.Test

class SilenceWatchdogTest {
    private var now = 100_000L
    private val tasks = mutableMapOf<Runnable, Long>()
    private var disconnects = 0
    private val watchdog = SilenceWatchdog(
        now = { now },
        postAt = { task, time -> tasks[task] = time },
        remove = { tasks.remove(it) },
        onTimeout = { disconnects++ },
    )

    private fun advance(ms: Long) {
        val end = now + ms
        while (true) {
            val next = tasks.minByOrNull { it.value } ?: break
            if (next.value > end) break
            now = next.value
            tasks.remove(next.key)
            next.key.run()
        }
        now = end
    }

    @Test fun continuousNoiseExtendsOnceAndStillDisconnectsWithoutRecognition() {
        watchdog.start(ConversationMode.CONTINUOUS_AUTO_LEAVE, 8, Turn.FOLLOW_UP)
        repeat(199) {
            advance(60)
            watchdog.onFrame(0.06f)
        }
        assertEquals(0, disconnects)
        advance(60)
        assertEquals(1, disconnects)
        assertTrue(tasks.isEmpty())
        advance(60_000)
        assertEquals(1, disconnects)
    }

    @Test fun briefEchoAndSeparatedBurstsDoNotExtend() {
        watchdog.start(ConversationMode.CONTINUOUS_AUTO_LEAVE, 5, Turn.FOLLOW_UP)
        repeat(12) {
            repeat(3) { watchdog.onFrame(0.2f) }
            watchdog.onFrame(0.059f)
        }
        repeat(2) { watchdog.onFrame(0.038f) }
        advance(5000)
        assertEquals(1, disconnects)
    }

    @Test fun emptySttDoesNotCancelButRecognizedSpeechAndTtsStartDo() {
        watchdog.start(ConversationMode.CONTINUOUS_AUTO_LEAVE, 5, Turn.FOLLOW_UP)
        watchdog.onStt("  ")
        watchdog.onStt(null)
        advance(5000)
        assertEquals(1, disconnects)

        watchdog.start(ConversationMode.SINGLE_TURN, 5)
        repeat(4) { watchdog.onFrame(0.1f) }
        advance(10_001)
        watchdog.onStt("请开空调")
        assertTrue(tasks.isEmpty())
        watchdog.start(ConversationMode.CONTINUOUS_AUTO_LEAVE, 8, Turn.FOLLOW_UP)
        watchdog.onTtsStart()
        advance(60_000)
        assertEquals(1, disconnects)
    }

    @Test fun firstOpenRetryAndConfirmationAllowAtLeastTenSeconds() {
        for (mode in listOf(ConversationMode.SINGLE_TURN, ConversationMode.CONTINUOUS_AUTO_LEAVE)) {
            val before = disconnects
            assertEquals(10, watchdog.start(mode, 5))
            advance(9_999)
            assertEquals(before, disconnects)
            advance(1)
            assertEquals(before + 1, disconnects)
            assertEquals(12, watchdog.start(mode, 12))
            advance(12_000)
            assertEquals(before + 2, disconnects)
            assertEquals(10, watchdog.start(mode, 8, Turn.CONFIRMATION))
            advance(10_000)
            assertEquals(before + 3, disconnects)
        }
    }

    @Test fun unlimitedChatNeverArmsEvenForConfirmation() {
        for (turn in Turn.entries) {
            assertNull(watchdog.start(ConversationMode.UNLIMITED_CHAT, 5, turn))
            repeat(10) { watchdog.onFrame(0.9f) }
            assertTrue(tasks.isEmpty())
            advance(60_000)
        }
        assertEquals(0, disconnects)
    }

    @Test fun staleCallbackAndOldFramesCannotAffectNextListeningWindow() {
        watchdog.start(ConversationMode.CONTINUOUS_AUTO_LEAVE, 5, Turn.FOLLOW_UP)
        val old = tasks.keys.single()
        repeat(3) { watchdog.onFrame(0.1f) }
        advance(4_900)
        watchdog.start(ConversationMode.CONTINUOUS_AUTO_LEAVE, 8, Turn.FOLLOW_UP)
        watchdog.onFrame(0.1f)
        old.run()
        advance(7_999)
        assertEquals(0, disconnects)
        advance(1)
        assertEquals(1, disconnects)
        assertTrue(tasks.isEmpty())
    }
}
