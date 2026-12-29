package com.icar03.localvoice

import com.icar03.localvoice.xiaozhi.XiaozhiInterrupt
import com.icar03.localvoice.xiaozhi.XiaozhiState.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class XiaozhiInterruptTest {
    private var state = SPEAKING
    private var scheduled: Runnable? = null
    private var delayMs = 0L
    private val events = mutableListOf<String>()
    private val messages = mutableListOf<JSONObject>()
    private val interrupt = XiaozhiInterrupt(
        lock = this,
        postDelayed = { task, delay ->
            assertNull(scheduled)
            scheduled = task
            delayMs = delay
        },
        remove = { if (scheduled === it) scheduled = null },
        silence = { events += "mute" },
        sendAbort = { messages += JSONObject(it); events += "abort" },
        enterIdle = { state = IDLE },
        listen = { state = LISTENING; events += "listen" },
        disconnect = { state = DISCONNECTED; events += "disconnect" },
    )

    private fun tts(event: String) = interrupt.onTts(
        event, state,
        start = { state = SPEAKING; events += "play" },
        sentence = { events += "subtitle" },
        afterPlayback = { events += "post-TTS" },
    )

    @Test fun interruptMutesBeforeAbortAndWaitsForStopWithoutRunningSingleTurnCleanup() {
        assertTrue(interrupt.acceptsAudio(state))
        interrupt.toggleConnected(state, "session")
        val timeout = requireNotNull(scheduled)
        assertEquals(listOf("mute", "abort"), events)
        assertEquals(IDLE, state)
        val abort = messages.single()
        assertEquals("abort", abort.getString("type"))
        assertEquals("session", abort.getString("session_id"))
        assertFalse(abort.has("reason"))
        assertEquals(2, abort.length())
        assertTrue(interrupt.abortingTts)
        assertFalse(interrupt.acceptsAudio(SPEAKING))
        tts("start")
        tts("sentence_start")
        assertEquals(IDLE, state)
        assertEquals(listOf("mute", "abort"), events)
        tts("stop")
        assertNull(scheduled)
        assertFalse(interrupt.abortingTts)
        assertEquals(LISTENING, state)
        assertFalse(interrupt.acceptsAudio(state))
        timeout.run()
        tts("stop")
        assertEquals(listOf("mute", "abort", "listen"), events)
    }

    @Test fun missingAckOpensMicAfter240MsAndLateStopCannotCloseIt() {
        interrupt.toggleConnected(state, "")
        assertEquals(240L, delayMs)
        assertFalse(messages.single().has("session_id"))
        assertEquals(IDLE, state)
        requireNotNull(scheduled).run()
        assertNull(scheduled)
        assertEquals(LISTENING, state)
        tts("stop")
        assertEquals(listOf("mute", "abort", "listen"), events)
    }

    @Test fun thinkingAlsoAbortsAndAnotherTapDoesNotArmASecondTimeout() {
        state = IDLE
        assertFalse(interrupt.acceptsAudio(state))
        interrupt.toggleConnected(state, "session")
        interrupt.toggleConnected(state, "session")
        tts("start")
        tts("stop")
        assertEquals(listOf("mute", "abort", "listen"), events)
    }

    @Test fun textDuringSpeechImmediatelyAcceptsANewReplyAndDoesNotRestartMic() {
        interrupt.sendTextUtterance(state, "session") {
            assertFalse(interrupt.abortingTts)
            events += "detect"
        }
        assertNull(scheduled)
        assertFalse(messages.single().has("reason"))
        tts("stop") // late abort acknowledgement
        tts("start")
        assertTrue(interrupt.acceptsAudio(state))
        tts("sentence_start")
        tts("stop")
        assertEquals(listOf("mute", "abort", "detect", "play", "subtitle", "post-TTS"), events)
    }

    @Test fun textWhileWaitingForStopSupersedesTheScheduledMicRestart() {
        interrupt.toggleConnected(state, "session")
        val timeout = requireNotNull(scheduled)
        interrupt.sendTextUtterance(state, "session") { events += "detect" }
        assertNull(scheduled)
        tts("start")
        timeout.run()
        assertEquals(listOf("mute", "abort", "detect", "play"), events)
        assertEquals(SPEAKING, state)
    }

    @Test fun tappingWhileListeningDisconnectsWithoutAListenStop() {
        state = LISTENING
        interrupt.toggleConnected(state, "session")
        assertEquals(DISCONNECTED, state)
        assertEquals(listOf("disconnect"), events)
        assertTrue(messages.isEmpty())
        assertNull(scheduled)
    }

    @Test fun oldTimeoutCannotReopenMicAfterCleanupOrInterruptANewSession() {
        interrupt.toggleConnected(state, "first")
        val old = requireNotNull(scheduled)
        interrupt.reset()
        assertFalse(interrupt.abortingTts)
        assertNull(scheduled)
        interrupt.toggleConnected(state, "second")
        old.run()
        assertTrue(interrupt.abortingTts)
        assertEquals(IDLE, state)
        tts("stop")
        assertEquals(listOf("mute", "abort", "mute", "abort", "listen"), events)
    }
}
