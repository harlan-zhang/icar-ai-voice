package com.icar03.localvoice.xiaozhi

import com.icar03.localvoice.ConversationMode

/** Uses the same monotonic time base as Handler.postAtTime. */
internal class SilenceWatchdog(
    private val now: () -> Long,
    private val postAt: (Runnable, Long) -> Unit,
    private val remove: (Runnable) -> Unit,
    private val onTimeout: () -> Unit,
) {
    enum class Turn { MANUAL, FOLLOW_UP, CONFIRMATION }

    private companion object {
        const val SPEECH_RMS_THRESHOLD = 0.06f
        const val SPEECH_FRAMES_TO_EXTEND = 4 // 240 ms at 60 ms per Opus frame
        const val EXTENSION_MS = 4_000L
        const val MIN_MANUAL_SECONDS = 10
    }

    private var pending: Runnable? = null
    private var voiceFrames = 0
    private var deadline = 0L
    private var extended = false
    private var turn = Turn.MANUAL

    val awaitingFollowUp: Boolean
        @Synchronized get() = pending != null && turn != Turn.MANUAL

    @Synchronized
    fun start(mode: ConversationMode, seconds: Int, turn: Turn = Turn.MANUAL): Int? {
        cancel()
        if (mode == ConversationMode.UNLIMITED_CHAT) return null
        val wait = if (turn == Turn.FOLLOW_UP) seconds else maxOf(seconds, MIN_MANUAL_SECONDS)
        this.turn = turn
        voiceFrames = 0
        extended = false
        deadline = now() + wait * 1000L
        val task = object : Runnable {
            override fun run() {
                synchronized(this@SilenceWatchdog) {
                    if (pending !== this) return
                    // Keep the original callback armed. Only it can schedule the bounded remainder.
                    if (now() < deadline) {
                        postAt(this, deadline)
                        return
                    }
                    pending = null
                }
                onTimeout()
            }
        }
        pending = task
        postAt(task, deadline)
        return wait
    }

    @Synchronized
    fun onFrame(rms: Float) {
        if (pending == null || extended) return
        voiceFrames = if (rms >= SPEECH_RMS_THRESHOLD) voiceFrames + 1 else 0
        if (voiceFrames == SPEECH_FRAMES_TO_EXTEND && now() < deadline) {
            deadline += EXTENSION_MS
            extended = true
        }
    }

    fun onStt(text: String?) = !text.isNullOrBlank() && cancel()
    fun onTtsStart() = cancel()

    @Synchronized
    fun cancel(): Boolean {
        val task = pending ?: return false
        pending = null
        remove(task)
        return true
    }
}
