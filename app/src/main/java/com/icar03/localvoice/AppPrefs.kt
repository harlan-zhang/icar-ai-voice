package com.icar03.localvoice

import android.content.Context
import android.content.SharedPreferences
import android.media.MediaRecorder
import com.icar03.localvoice.car.SteeringTriggerMode
import com.icar03.localvoice.model.VehicleCapabilities
import com.icar03.localvoice.ui.ThemeMode

enum class ConversationMode(val code: Int, val label: String, val desc: String) {
    SINGLE_TURN(0, "单轮快控", "说完执行并播报完毕后，立刻静默断开"),
    CONTINUOUS_AUTO_LEAVE(1, "连续对话（静默退场）", "播报完继续聆听，超时无声自动静默退出，不播告别语"),
    UNLIMITED_CHAT(2, "畅聊模式（不限时）", "适合长途陪聊，播报完持续续听，不设本地静默超时");

    companion object {
        fun fromCode(code: Int): ConversationMode =
            values().firstOrNull { it.code == code } ?: CONTINUOUS_AUTO_LEAVE
    }
}

/**
 * Persists v1.0.0 onboarding progress, conversation mode, steering wheel key binding,
 * safety guard, and audio preferences.
 */
class AppPrefs internal constructor(private val sp: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))

    companion object {
        private const val PREFS_NAME = "icar_voice_v1_prefs"
        private const val KEY_MIC_SIZE = "floating_mic_size_dp"
        private const val KEY_MIC_X = "floating_mic_x"
        private const val KEY_MIC_Y = "floating_mic_y"
        internal const val DEFAULT_MIC_SIZE = 68
        private val MIC_SIZES = 48..104
        private const val KEY_AMAP_WEB = "amap_web_key"
        private const val KEY_ONBOARDING_DONE = "onboarding_done"
        private const val KEY_DISCLAIMER_ACCEPTED = "disclaimer_accepted"
        private const val KEY_XIAOZHI_BOUND = "xiaozhi_bound"
        private const val KEY_CONVERSATION_MODE = "conversation_mode"
        private const val KEY_AUTO_LEAVE_SEC = "auto_leave_sec"
        private const val KEY_SAFETY_GUARD = "safety_guard"
        private const val KEY_SENSITIVE_CONFIRM = "sensitive_confirm"
        private const val KEY_STEERING_TAKEOVER = "steering_takeover"
        // Start fresh once in 2.0.4, including installs with the old DOUBLE_OR_LONG default.
        private const val KEY_STEERING_MODE = "steering_trigger_mode_v2"
        private const val KEY_LEARNED_KEYCODE = "learned_keycode"
        private const val KEY_AUDIO_SOURCE = "audio_source"
        private const val KEY_DRY_RUN_MODE = "dry_run_mode" // -1=auto, 0=live, 1=dry
        private const val KEY_VEHICLE_CAPABILITIES = "vehicle_capabilities_json"
        private const val KEY_VEHICLE_MANUAL_OVERRIDE = "vehicle_manual_override"
    }

    var floatingMicSizeDp: Int
        get() = sp.getInt(KEY_MIC_SIZE, DEFAULT_MIC_SIZE).coerceIn(MIC_SIZES)
        set(value) = sp.edit().putInt(KEY_MIC_SIZE, value.coerceIn(MIC_SIZES)).apply()

    // Relative to the available travel, so an edge stays anchored after rotation or resizing.
    internal var floatingMicPosition: Pair<Float, Float>?
        get() {
            val x = sp.getFloat(KEY_MIC_X, -1f)
            val y = sp.getFloat(KEY_MIC_Y, -1f)
            return if (x in 0f..1f && y in 0f..1f) x to y else null
        }
        set(value) {
            val edit = sp.edit()
            if (value == null) edit.remove(KEY_MIC_X).remove(KEY_MIC_Y)
            else edit.putFloat(KEY_MIC_X, value.first).putFloat(KEY_MIC_Y, value.second)
            edit.apply()
        }

    internal var themeMode: ThemeMode
        get() {
            val saved = sp.getString("theme_mode", null)
            return ThemeMode.entries.firstOrNull { it.name == saved } ?: ThemeMode.AUTO
        }
        set(value) { sp.edit().putString("theme_mode", value.name).apply() }

    var amapWebKey: String
        get() = sp.getString(KEY_AMAP_WEB, BuildConfig.DEFAULT_AMAP_WEB_KEY).orEmpty()
        set(value) = sp.edit().putString(KEY_AMAP_WEB, value.trim()).apply()

    val amapStatus: String
        get() = amapWebKey.let {
            when {
                it.isEmpty() -> "未配置，使用免 Key 的 Photon"
                it.length <= 8 -> "已配置 · ****"
                else -> "已配置 · ${it.take(4)}****${it.takeLast(4)}"
            }
        }

    var onboardingDone: Boolean
        get() = sp.getBoolean(KEY_ONBOARDING_DONE, false)
        set(v) = sp.edit().putBoolean(KEY_ONBOARDING_DONE, v).apply()

    var disclaimerAccepted: Boolean
        get() = sp.getBoolean(KEY_DISCLAIMER_ACCEPTED, false)
        set(v) = sp.edit().putBoolean(KEY_DISCLAIMER_ACCEPTED, v).apply()

    var xiaozhiBound: Boolean
        get() = sp.getBoolean(KEY_XIAOZHI_BOUND, false)
        set(v) = sp.edit().putBoolean(KEY_XIAOZHI_BOUND, v).apply()

    var conversationMode: ConversationMode
        get() = ConversationMode.fromCode(sp.getInt(KEY_CONVERSATION_MODE, ConversationMode.CONTINUOUS_AUTO_LEAVE.code))
        set(v) = sp.edit().putInt(KEY_CONVERSATION_MODE, v.code).apply()

    /** Allowed values: 5, 8, 12 seconds (default 8s). */
    var autoLeaveSeconds: Int
        get() = sp.getInt(KEY_AUTO_LEAVE_SEC, 8).coerceIn(5, 15)
        set(v) = sp.edit().putInt(KEY_AUTO_LEAVE_SEC, v.coerceIn(5, 15)).apply()

    var safetyGuardEnabled: Boolean
        get() = sp.getBoolean(KEY_SAFETY_GUARD, true)
        set(v) = sp.edit().putBoolean(KEY_SAFETY_GUARD, v).apply()

    var sensitiveConfirmEnabled: Boolean
        get() = sp.getBoolean(KEY_SENSITIVE_CONFIRM, true)
        set(v) = sp.edit().putBoolean(KEY_SENSITIVE_CONFIRM, v).apply()

    var steeringTakeoverEnabled: Boolean
        get() = sp.getBoolean(KEY_STEERING_TAKEOVER, true)
        set(v) = sp.edit().putBoolean(KEY_STEERING_TAKEOVER, v).apply()

    var steeringTriggerMode: SteeringTriggerMode
        get() {
            val saved = sp.getString(KEY_STEERING_MODE, null)
            return SteeringTriggerMode.entries.firstOrNull { it.name == saved } ?: SteeringTriggerMode.SHORT_TAKEOVER
        }
        set(value) = sp.edit().putString(KEY_STEERING_MODE, value.name).apply()

    var learnedSteeringKeyCode: Int
        get() = sp.getInt(KEY_LEARNED_KEYCODE, -1)
        set(v) = sp.edit().putInt(KEY_LEARNED_KEYCODE, v).apply()

    var audioSource: Int
        get() = sp.getInt(KEY_AUDIO_SOURCE, MediaRecorder.AudioSource.VOICE_RECOGNITION)
        set(v) = sp.edit().putInt(KEY_AUDIO_SOURCE, v).apply()

    /**
     * -1 = Auto (live when VirtualCarService connected, dry-run on phone)
     *  0 = Force live
     *  1 = Force dry-run
     */
    var dryRunMode: Int
        get() = sp.getInt(KEY_DRY_RUN_MODE, -1)
        set(v) = sp.edit().putInt(KEY_DRY_RUN_MODE, v).apply()

    var vehicleCapabilities: VehicleCapabilities
        get() = VehicleCapabilities.fromJsonString(sp.getString(KEY_VEHICLE_CAPABILITIES, null))
        set(v) = sp.edit().putString(KEY_VEHICLE_CAPABILITIES, v.toJsonString()).apply()

    var vehicleConfigManualOverride: Boolean
        get() = sp.getBoolean(KEY_VEHICLE_MANUAL_OVERRIDE, false)
        set(v) = sp.edit().putBoolean(KEY_VEHICLE_MANUAL_OVERRIDE, v).apply()
}
