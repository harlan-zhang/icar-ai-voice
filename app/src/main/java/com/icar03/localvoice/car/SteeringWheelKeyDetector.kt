package com.icar03.localvoice.car

enum class SteeringTriggerReason(val label: String) {
    DOUBLE_CLICK("方向盘语音键双击"),
    LONG_PRESS("方向盘语音键长按"),
}

interface KeyTimerScheduler {
    fun schedule(delayMs: Long, task: Runnable): Any
    fun cancel(token: Any)
}

/**
 * Detects BOTH double-click and long-press gestures on the steering wheel voice key
 * (from VirtualCarService HW_KEY_INPUT #551 or AccessibilityService KeyEvent).
 *
 * - Single short press: passes through untouched
 * - Double-click (2 presses within [doubleClickWindowMs]): triggers Xiaozhi takeover
 * - Long-press (held >= [longPressMs]): triggers Xiaozhi takeover immediately
 * - Deduplicates dual-source events (CAN + KeyEvent) arriving within 45ms.
 */
class SteeringWheelKeyDetector(
    private val scheduler: KeyTimerScheduler? = null,
    private val doubleClickWindowMs: Long = 550L,
    private val longPressMs: Long = 650L,
    private val cooldownMs: Long = 1200L,
    private val onTakeover: (SteeringTriggerReason, Int) -> Unit,
    private val onKeyLearned: (Int) -> Unit = {},
) {

    companion object {
        // Common AAOS / Android voice-assist keycodes
        val DEFAULT_VOICE_KEYCODES = setOf(231, 219, 84) // KEYCODE_VOICE_ASSIST, KEYCODE_ASSIST, KEYCODE_SEARCH
    }

    @Volatile
    var enabled: Boolean = true

    @Volatile
    var learnedKeyCode: Int = -1

    @Volatile
    private var learningMode: Boolean = false

    private var isKeyDown = false
    private var downTimeMs = 0L
    private var lastTapUpTimeMs = 0L
    private var lastTriggerTimeMs = 0L
    private var longPressFiredForCurrentDown = false
    private var longPressToken: Any? = null

    private var lastRawKeyCode = -1
    private var lastRawIsDown = false
    private var lastRawEventMs = 0L

    fun startLearning() {
        learningMode = true
    }

    fun stopLearning() {
        learningMode = false
    }

    fun isLearning(): Boolean = learningMode

    fun matchesTargetKey(keyCode: Int): Boolean {
        if (keyCode <= 0) return false
        return if (learnedKeyCode > 0) {
            keyCode == learnedKeyCode
        } else {
            keyCode in DEFAULT_VOICE_KEYCODES
        }
    }

    /**
     * Feed raw hardware key edge. Returns true if the detector recognized & handled a takeover gesture.
     */
    @Synchronized
    fun onKeyEdge(isDown: Boolean, keyCode: Int, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (keyCode <= 0) return false

        // Deduplicate identical edge arriving simultaneously from HW_KEY_INPUT + KeyEvent
        if (keyCode == lastRawKeyCode && isDown == lastRawIsDown && (nowMs - lastRawEventMs) in 0..45) {
            return false
        }
        lastRawKeyCode = keyCode
        lastRawIsDown = isDown
        lastRawEventMs = nowMs

        if (learningMode) {
            if (isDown) {
                learnedKeyCode = keyCode
                learningMode = false
                onKeyLearned(keyCode)
            }
            return true
        }

        if (!enabled || !matchesTargetKey(keyCode)) {
            return false
        }

        if (isDown) {
            if (isKeyDown) return false // Ignore key-repeat DOWN events
            isKeyDown = true
            downTimeMs = nowMs
            longPressFiredForCurrentDown = false

            // Check double-click on second DOWN within window after first UP
            if (lastTapUpTimeMs > 0L && (nowMs - lastTapUpTimeMs) <= doubleClickWindowMs) {
                lastTapUpTimeMs = 0L
                cancelLongPressTimer()
                if (nowMs - lastTriggerTimeMs >= cooldownMs) {
                    lastTriggerTimeMs = nowMs
                    longPressFiredForCurrentDown = true // suppress long-press on same press
                    onTakeover(SteeringTriggerReason.DOUBLE_CLICK, keyCode)
                    return true
                }
                return false
            }

            // Schedule immediate long-press trigger if scheduler is available
            cancelLongPressTimer()
            scheduler?.let { sched ->
                val capturedDown = nowMs
                longPressToken = sched.schedule(longPressMs) {
                    synchronized(this) {
                        if (isKeyDown && downTimeMs == capturedDown && !longPressFiredForCurrentDown) {
                            longPressFiredForCurrentDown = true
                            lastTapUpTimeMs = 0L
                            val tNow = capturedDown + longPressMs
                            if (tNow - lastTriggerTimeMs >= cooldownMs) {
                                lastTriggerTimeMs = tNow
                                onTakeover(SteeringTriggerReason.LONG_PRESS, keyCode)
                            }
                        }
                    }
                }
            }
            return false
        } else {
            // Key UP
            if (!isKeyDown) return false
            isKeyDown = false
            cancelLongPressTimer()

            val holdDuration = nowMs - downTimeMs
            if (longPressFiredForCurrentDown) {
                longPressFiredForCurrentDown = false
                return false
            }

            // Fallback long-press detection on UP when running without async scheduler (e.g. unit tests)
            if (holdDuration >= longPressMs) {
                lastTapUpTimeMs = 0L
                if (nowMs - lastTriggerTimeMs >= cooldownMs) {
                    lastTriggerTimeMs = nowMs
                    onTakeover(SteeringTriggerReason.LONG_PRESS, keyCode)
                    return true
                }
                return false
            }

            // Short release: remember timestamp as candidate first tap of a double-click
            lastTapUpTimeMs = nowMs
            return false
        }
    }

    private fun cancelLongPressTimer() {
        longPressToken?.let { token ->
            scheduler?.cancel(token)
            longPressToken = null
        }
    }
}
