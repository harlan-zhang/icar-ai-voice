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
        private const val SUPERCAR = "com.tencent.supercar"
        private val OEM_SPEECH_PACKAGES = setOf(
            "com.mengbo.speechagent",
            "com.mengbo.mbspeechserver",
            "com.mengbo.aiservice",
            "com.chery.speech",
            "com.tencent.wecarspeech",
            SUPERCAR,
            "com.iflytek.cutefly.speechclient.hmi",
            "com.iflytek.autofly.voice",
        )

        @Volatile
        var instance: VoiceKeyAccessibilityService? = null
            private set

        fun dismissOemVoiceIfVisible(): Boolean {
            val svc = instance ?: return false
            svc.handler.removeCallbacks(svc.retry)
            if (svc.dismissIfSpeechWindow()) return true
            // The OEM overlay can appear after the key was released.
            svc.handler.postDelayed(svc.retry, 150L)
            svc.handler.postDelayed(svc.retry, 350L)
            return false
        }

        internal fun speechWindow(
            foreground: String,
            active: String,
            oemConnected: Boolean = false,
            isAwake: () -> Boolean = { false },
        ): String? {
            val current = active.ifBlank { foreground }
            if (current !in OEM_SPEECH_PACKAGES) return null
            // Supercar also owns an idle overlay. Never send BACK for that window.
            if (current == SUPERCAR && oemConnected && !isAwake()) return null
            return current
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val retry = Runnable { if (instance === this) dismissIfSpeechWindow() }
    private var foregroundPackage = ""

    @Suppress("DEPRECATION")
    private fun dismissIfSpeechWindow(): Boolean {
        // A newer active window takes precedence over a delayed accessibility event.
        val root = rootInActiveWindow
        val active = try { root?.packageName?.toString().orEmpty() } finally { root?.recycle() }
        val oem = VoiceAssistantRuntime.get(this).oemSpeechSuppressor
        val speech = speechWindow(foregroundPackage, active, oem.isConnected(), oem::isOemSpeechAwake)
            ?: return false
        if (!performGlobalAction(GLOBAL_ACTION_BACK)) return false
        handler.removeCallbacks(retry)
        foregroundPackage = ""
        Log.i(TAG, "Dismissed OEM voice overlay ($speech) via BACK")
        return true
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
