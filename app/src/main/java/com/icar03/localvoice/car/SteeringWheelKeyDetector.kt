package com.icar03.localvoice.car

enum class SteeringTriggerMode(val label: String) {
    SHORT_TAKEOVER("短按接管小智（保留原车长按）"),
    DOUBLE_OR_LONG("双击 / 长按（保留原车短按语音）"),
}

enum class SteeringTriggerReason(val label: String) {
    SHORT_PRESS("方向盘语音键短按"),
    DOUBLE_CLICK("方向盘语音键双击"),
    LONG_PRESS("方向盘语音键长按"),
}

enum class SteeringKeySource(val label: String) {
    CAN("CAN#551"), ACCESSIBILITY("Accessibility"), ACTIVITY("MainActivity"),
}

interface KeyTimerScheduler {
    fun schedule(delayMs: Long, task: Runnable): Any
    fun cancel(token: Any)
}

/** One physical press can reach us through both the Chery bus and Android key dispatch. */
class SteeringWheelKeyDetector(
    private val scheduler: KeyTimerScheduler? = null,
    private val doubleClickWindowMs: Long = 550L,
    private val longPressMs: Long = 650L,
    private val cooldownMs: Long = 600L,
    private val onTakeover: (SteeringTriggerReason, Int) -> Unit,
    private val onKeyLearned: (Int) -> Unit = {},
) {
    companion object {
        val DEFAULT_VOICE_KEYCODES = setOf(582, 231, 219, 84)
        private val S56_VOICE_CODES = setOf(582, 231)
        private const val DUPLICATE_MS = 120L
    }

    private data class Press(
        val code: Int, val source: SteeringKeySource, val downAt: Long,
        var consumed: Boolean = false,
    )

    @Volatile var enabled = true
        @Synchronized set(value) {
            if (field != value) clearGesture()
            field = value
        }
    @Volatile var triggerMode = SteeringTriggerMode.SHORT_TAKEOVER
        @Synchronized set(value) {
            if (field != value) clearGesture()
            field = value
        }
    @Volatile var learnedKeyCode = -1
        @Synchronized set(value) {
            if (field != value) clearGesture()
            field = value
        }

    @Volatile private var learningMode = false
    private var down: Press? = null
    private var previous: Press? = null
    private var releasedAt = 0L
    private var lastTrigger: Long? = null
    private var longPressToken: Any? = null

    @Synchronized fun startLearning() {
        clearGesture()
        learningMode = true
    }

    fun stopLearning() { learningMode = false }
    fun isLearning() = learningMode

    @Synchronized fun restoreDefaults() {
        stopLearning()
        learnedKeyCode = -1
        clearGesture()
    }

    fun matchesTargetKey(keyCode: Int): Boolean {
        if (keyCode <= 0) return false
        val learned = learnedKeyCode
        if (learned <= 0) return keyCode in DEFAULT_VOICE_KEYCODES
        // Learning CAN 582 must still recognize the matching system event.
        return keyCode == learned || (learned in S56_VOICE_CODES && keyCode in S56_VOICE_CODES)
    }

    fun onKeyEdge(isDown: Boolean, keyCode: Int, nowMs: Long = System.nanoTime() / 1_000_000L,
                  source: SteeringKeySource = SteeringKeySource.ACTIVITY): Boolean =
        onInput(HwKeyEdge(keyCode, if (isDown) HwKeyState.PRESS else HwKeyState.RELEASE), source, nowMs)

    fun onDirectLongPress(keyCode: Int, nowMs: Long) =
        onInput(HwKeyEdge(keyCode, HwKeyState.LONG_PRESS), SteeringKeySource.CAN, nowMs)

    @Synchronized
    fun onInput(edge: HwKeyEdge, source: SteeringKeySource, nowMs: Long): Boolean {
        val (keyCode, state) = edge
        if (keyCode <= 0) return false
        if (learningMode) {
            if (state != HwKeyState.RELEASE) {
                learnedKeyCode = keyCode
                learningMode = false
                val learned = Press(keyCode, source, nowMs, consumed = true)
                if (state == HwKeyState.PRESS) down = learned else finish(learned, nowMs)
                onKeyLearned(keyCode)
            }
            return true
        }
        if (!matchesTargetKey(keyCode)) return false
        val current = down
        val shortMode = triggerMode == SteeringTriggerMode.SHORT_TAKEOVER
        if (current != null) {
            if (state == HwKeyState.PRESS) return current.consumed // Repeat or mirrored DOWN.
            val held = state == HwKeyState.LONG_PRESS || nowMs - current.downAt >= longPressMs
            if (!current.consumed) {
                if (shortMode && !held) fire(current, SteeringTriggerReason.SHORT_PRESS, nowMs)
                if (!shortMode && held) fire(current, SteeringTriggerReason.LONG_PRESS, nowMs)
            }
            // A CAN long-press summary ends this gesture even when the UP is still in flight.
            return finish(current, nowMs)
        }
        val last = previous
        val recent = last != null && nowMs - releasedAt in 0 until DUPLICATE_MS
        if (state == HwKeyState.RELEASE) return recent && last?.consumed == true

        // A short-press summary may follow the raw press/release pair, or precede the Android DOWN.
        if (last != null && recent && (state == HwKeyState.SHORT_PRESS ||
                (state == HwKeyState.LONG_PRESS && last.consumed) ||
                (state == HwKeyState.PRESS && (last.code != keyCode || last.source != source) &&
                    nowMs - last.downAt in 0 until DUPLICATE_MS))) {
            return last.consumed
        }
        if (!enabled) return false
        val press = Press(keyCode, source, nowMs)
        down = press
        if (shortMode) {
            if (state == HwKeyState.PRESS) return false
            if (state == HwKeyState.SHORT_PRESS) fire(press, SteeringTriggerReason.SHORT_PRESS, nowMs)
            return finish(press, nowMs)
        }
        when {
            state == HwKeyState.LONG_PRESS -> fire(press, SteeringTriggerReason.LONG_PRESS, nowMs)
            last != null && !last.consumed && nowMs - releasedAt in 0..doubleClickWindowMs ->
                fire(press, SteeringTriggerReason.DOUBLE_CLICK, nowMs)
            state == HwKeyState.PRESS -> {
                longPressToken = scheduler?.schedule(longPressMs) {
                    synchronized(this) {
                        if (down === press && !press.consumed) {
                            fire(press, SteeringTriggerReason.LONG_PRESS, press.downAt + longPressMs)
                        }
                    }
                }
            }
        }
        return if (state == HwKeyState.PRESS) press.consumed else finish(press, nowMs)
    }

    private fun fire(press: Press, reason: SteeringTriggerReason, now: Long) {
        // Short takeover must pass both DOWN and UP so the OEM long-press timer can stop.
        press.consumed = reason != SteeringTriggerReason.SHORT_PRESS
        if (lastTrigger?.let { now - it < cooldownMs } == true) return
        lastTrigger = now
        onTakeover(reason, press.code)
    }

    private fun finish(press: Press, now: Long): Boolean {
        clearGesture()
        previous = press
        releasedAt = now
        return press.consumed
    }

    private fun clearGesture() {
        longPressToken?.let { scheduler?.cancel(it) }
        longPressToken = null
        down = null
        previous = null
    }
}
