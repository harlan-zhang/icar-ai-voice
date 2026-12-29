package com.icar03.localvoice.car

import android.accessibilityservice.AccessibilityService
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import com.icar03.localvoice.VoiceAssistantRuntime

/**
 * Optional AccessibilityService for iCAR 03 steering wheel voice button takeover:
 * 1. Captures Android KeyEvents (fallback / companion to VirtualCarService HW_KEY_INPUT #551)
 * 2. Dismisses OEM voice overlay via GLOBAL_ACTION_BACK when double-click/long-press triggers Xiaozhi
 */
class VoiceKeyAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "VoiceKeyA11y"
        private val OEM_SPEECH_PACKAGES = setOf(
            "com.mengbo.speechagent",
            "com.mengbo.mbspeechserver",
            "com.tencent.wecarspeech",
        )

        @Volatile
        var instance: VoiceKeyAccessibilityService? = null
            private set

        @Volatile
        var lastForegroundPackage: String = ""
            private set

        fun dismissOemVoiceIfVisible(): Boolean {
            val svc = instance ?: return false
            if (lastForegroundPackage in OEM_SPEECH_PACKAGES) {
                Log.i(TAG, "Dismissing OEM voice overlay ($lastForegroundPackage) via BACK")
                return svc.performGlobalAction(GLOBAL_ACTION_BACK)
            }
            return false
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i(TAG, "VoiceKeyAccessibilityService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        if (pkg.isNotEmpty()) {
            lastForegroundPackage = pkg
        }
    }

    override fun onKeyEvent(event: KeyEvent?): Boolean {
        if (event == null) return false
        val isDown = when (event.action) {
            KeyEvent.ACTION_DOWN -> true
            KeyEvent.ACTION_UP -> false
            else -> return false
        }
        val runtime = VoiceAssistantRuntime.get(this)
        val handled = runtime.steeringKeyDetector.onKeyEdge(isDown, event.keyCode, event.eventTime)
        if (handled) {
            Log.i(TAG, "Intercepted steering key via A11y: keyCode=${event.keyCode} down=$isDown")
        }
        return handled
    }

    override fun onInterrupt() {
        // No-op
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }
}
