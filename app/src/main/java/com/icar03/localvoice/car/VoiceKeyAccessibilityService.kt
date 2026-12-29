package com.icar03.localvoice.car

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import com.icar03.localvoice.VoiceAssistantRuntime

/** Android key filtering complements the read-only CAN event stream. */
class VoiceKeyAccessibilityService : AccessibilityService() {
    companion object {
        private const val TAG = "VoiceKeyA11y"
        private val OEM_SPEECH_PACKAGES = setOf(
            "com.mengbo.speechagent",
            "com.mengbo.mbspeechserver",
            "com.mengbo.aiservice",
            "com.chery.speech",
            "com.tencent.wecarspeech",
        )

        @Volatile
        var instance: VoiceKeyAccessibilityService? = null
            private set

        fun dismissOemVoiceIfVisible(): Boolean {
            val svc = instance ?: return false
            val dismissed = svc.dismissIfSpeechWindow()
            // The OEM overlay can appear after the CAN callback. Check the foreground again.
            svc.handler.removeCallbacks(svc.retry)
            svc.handler.postDelayed(svc.retry, 150L)
            return dismissed
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val retry = Runnable { if (instance === this) dismissIfSpeechWindow() }
    private var foregroundPackage = ""

    private fun dismissIfSpeechWindow(): Boolean {
        if (foregroundPackage !in OEM_SPEECH_PACKAGES) return false
        Log.i(TAG, "Dismissing OEM voice overlay ($foregroundPackage) via BACK")
        return performGlobalAction(GLOBAL_ACTION_BACK)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i(TAG, "VoiceKeyAccessibilityService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            foregroundPackage = event.packageName?.toString().orEmpty()
        }
    }

    override fun onKeyEvent(event: KeyEvent?): Boolean {
        if (event == null) return false
        return VoiceAssistantRuntime.get(this).dispatchSteeringKey(event, SteeringKeySource.ACCESSIBILITY)
    }

    override fun onInterrupt() {
        handler.removeCallbacks(retry)
        foregroundPackage = ""
    }

    override fun onDestroy() {
        handler.removeCallbacks(retry)
        if (instance === this) instance = null
        super.onDestroy()
    }
}
