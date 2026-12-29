package com.icar03.localvoice.xiaozhi

import org.json.JSONObject

/** The client serializes taps, socket messages and the timeout on the same monitor. */
internal class XiaozhiInterrupt(
    private val lock: Any,
    private val postDelayed: (Runnable, Long) -> Unit,
    private val remove: (Runnable) -> Unit,
    private val silence: () -> Unit,
    private val sendAbort: (String) -> Unit,
    private val enterIdle: () -> Unit,
    private val listen: () -> Unit,
    private val disconnect: () -> Unit,
) {
    @Volatile
    var abortingTts = false
        private set
    private var fallback: Runnable? = null

    fun toggleConnected(state: XiaozhiState, sessionId: String) {
        when (state) {
            XiaozhiState.LISTENING -> disconnect()
            XiaozhiState.IDLE, XiaozhiState.SPEAKING ->
                if (!abortingTts) abortSpeaking(sessionId, resumeListening = true)
            else -> Unit
        }
    }

    private fun abortSpeaking(sessionId: String, resumeListening: Boolean) {
        abortingTts = true
        silence()
        val message = JSONObject().put("type", "abort")
        if (sessionId.isNotEmpty()) message.put("session_id", sessionId)
        sendAbort(message.toString())
        enterIdle()
        if (!resumeListening) return

        // The presence of this exact task represents the pending manual listen.
        val task = object : Runnable {
            override fun run() {
                synchronized(lock) {
                    if (fallback === this) finishAbort()
                }
            }
        }
        fallback = task
        postDelayed(task, 240L)
    }

    fun sendTextUtterance(state: XiaozhiState, sessionId: String, detect: () -> Unit) {
        if (state == XiaozhiState.SPEAKING) abortSpeaking(sessionId, resumeListening = false)
        // Text supersedes a pending mic restart. Accept the reply as soon as detect is sent.
        reset()
        detect()
    }

    fun acceptsAudio(state: XiaozhiState) = !abortingTts && state == XiaozhiState.SPEAKING

    fun onTts(
        event: String,
        state: XiaozhiState,
        start: () -> Unit,
        sentence: () -> Unit,
        afterPlayback: () -> Unit,
    ) {
        if (abortingTts) {
            if (event == "stop") finishAbort()
            return
        }
        when (event) {
            "start" -> start()
            "sentence_start" -> if (state == XiaozhiState.SPEAKING) sentence()
            "stop" -> if (state == XiaozhiState.SPEAKING) afterPlayback()
        }
    }

    private fun finishAbort() {
        val resume = fallback != null
        reset()
        if (resume) listen()
    }

    fun reset() {
        fallback?.let(remove)
        fallback = null
        abortingTts = false
    }
}
