package com.icar03.localvoice

import android.content.SharedPreferences
import com.icar03.localvoice.car.SteeringTriggerMode
import com.icar03.localvoice.overlay.MicPosition
import com.icar03.localvoice.overlay.placeMic
import com.icar03.localvoice.xiaozhi.XiaozhiOtaClient
import java.lang.reflect.Proxy
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class BindingAndOverlayTest {
    @Test fun steeringModeAndLearnedCodePersistAndCanReturnToDefaults() {
        val store = memoryPreferences()
        val prefs = AppPrefs(store)
        assertEquals(SteeringTriggerMode.SHORT_TAKEOVER, prefs.steeringTriggerMode)
        store.edit().putString("steering_trigger_mode", "SINGLE_TAKEOVER").apply()
        assertEquals(SteeringTriggerMode.SHORT_TAKEOVER, AppPrefs(store).steeringTriggerMode)
        prefs.steeringTriggerMode = SteeringTriggerMode.DOUBLE_OR_LONG
        prefs.learnedSteeringKeyCode = 502
        val restored = AppPrefs(store)
        assertEquals(SteeringTriggerMode.DOUBLE_OR_LONG, restored.steeringTriggerMode)
        assertEquals(502, restored.learnedSteeringKeyCode)
        restored.learnedSteeringKeyCode = -1
        store.edit().putString("steering_trigger_mode_v2", "unknown").apply()
        assertEquals(SteeringTriggerMode.SHORT_TAKEOVER, prefs.steeringTriggerMode)
        assertEquals(-1, prefs.learnedSteeringKeyCode)
    }

    @Test fun upgradeResetsLegacyDoubleOrLongOnceAndKeepsNewManualChoice() {
        val store = memoryPreferences()
        store.edit().putString("steering_trigger_mode", "DOUBLE_OR_LONG").apply()
        val upgraded = AppPrefs(store)
        assertEquals(SteeringTriggerMode.SHORT_TAKEOVER, upgraded.steeringTriggerMode)
        upgraded.steeringTriggerMode = SteeringTriggerMode.DOUBLE_OR_LONG
        assertEquals("DOUBLE_OR_LONG", store.getString("steering_trigger_mode_v2", null))
        assertEquals(SteeringTriggerMode.DOUBLE_OR_LONG, AppPrefs(store).steeringTriggerMode)
        upgraded.steeringTriggerMode = SteeringTriggerMode.SHORT_TAKEOVER
        assertEquals(SteeringTriggerMode.SHORT_TAKEOVER, AppPrefs(store).steeringTriggerMode)
    }

    @Test fun resetReplacesBothIdsAndRemovesOnlyWebSocketCredentials() {
        val prefs = memoryPreferences()
        val ota = XiaozhiOtaClient(prefs)
        ota.setOtaUrl("https://example.org/voice/ota/")
        val original = ota.getIdentity()
        ota.cacheWebSocket(original, "wss://example.org/voice", "test-token", 3)
        assertEquals("test-token", ota.getCachedWsToken())
        assertEquals(3, ota.getCachedWsVersion())
        ota.resetBinding()

        val reopened = XiaozhiOtaClient(prefs)
        val fresh = reopened.getIdentity()
        assertEquals(fresh, ota.getIdentity())
        assertNotEquals(original.deviceId, fresh.deviceId)
        assertTrue(Regex("02:ca:03(:[0-9a-f]{2}){3}").matches(fresh.deviceId))
        assertNotEquals(original.clientId, fresh.clientId)
        assertEquals(4, UUID.fromString(fresh.clientId).version())
        assertEquals("https://example.org/voice/ota/", fresh.otaUrl)
        for (key in listOf("ws_url", "ws_token", "ws_version")) assertFalse(prefs.contains(key))
        assertEquals("", reopened.getCachedWsUrl())
        assertEquals("", reopened.getCachedWsToken())
        assertEquals(1, reopened.getCachedWsVersion())
    }

    @Test fun staleBootstrapCannotRestoreOldCredentialsOrOverwriteANewBinding() {
        val ota = XiaozhiOtaClient(memoryPreferences())
        val old = ota.getIdentity()
        ota.resetBinding()
        ota.cacheWebSocket(old, "wss://example.org/old", "old-token", 3)
        assertEquals("", ota.getCachedWsUrl())
        val fresh = ota.getIdentity()
        assertEquals(XiaozhiOtaClient.DEFAULT_OTA_URL, fresh.otaUrl)
        ota.cacheWebSocket(fresh, "wss://example.org/new", "new-token", 2)
        ota.cacheWebSocket(old, "wss://example.org/old", "old-token", 3)
        assertEquals("wss://example.org/new", ota.getCachedWsUrl())
        assertEquals("new-token", ota.getCachedWsToken())
        assertEquals(2, ota.getCachedWsVersion())
    }

    @Test fun floatingMicSizeDefaultsToMediumClampsAndSurvivesRecreation() {
        val store = memoryPreferences()
        val prefs = AppPrefs(store)
        assertEquals(68, prefs.floatingMicSizeDp)
        for (value in listOf(Int.MIN_VALUE, 48, 54, 68, 84, 100, 104, Int.MAX_VALUE)) {
            prefs.floatingMicSizeDp = value
            assertEquals(value.coerceIn(48, 104), AppPrefs(store).floatingMicSizeDp)
        }
        store.edit().putInt("floating_mic_size_dp", -1).apply()
        assertEquals(48, prefs.floatingMicSizeDp)
        store.edit().putInt("floating_mic_size_dp", 200).apply()
        assertEquals(104, prefs.floatingMicSizeDp)
    }

    @Test fun savedPositionSurvivesRotationAndCaptionUsesTheFreeSide() {
        val store = memoryPreferences()
        val prefs = AppPrefs(store)
        assertNull(prefs.floatingMicPosition)
        prefs.floatingMicPosition = 1f to .5f
        assertEquals(1f to .5f, AppPrefs(store).floatingMicPosition)
        assertEquals(MicPosition(0, 0, false, 302), placeMic(370, 720, 68, -16, -22))
        assertEquals(MicPosition(620, 270, true, 620), placeMic(720, 370, 100, 999, 800))
        assertEquals(MicPosition(0, 0, false, 0), placeMic(42, 48, 100, 2, 3))
    }

    // Exercise production preference access on the JVM without an Android runtime or network.
    private fun memoryPreferences(): SharedPreferences {
        val values = mutableMapOf<String, Any?>()
        val type = SharedPreferences::class.java
        val editor = SharedPreferences.Editor::class.java
        return Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
            when (method.name) {
                "getString", "getInt", "getFloat" -> values[args[0]] ?: args[1]
                "contains" -> values.containsKey(args[0])
                "edit" -> {
                    val pending = values.toMutableMap()
                    Proxy.newProxyInstance(editor.classLoader, arrayOf(editor)) { proxy, op, params ->
                        when (op.name) {
                            "putString", "putInt", "putFloat" -> pending[params[0] as String] = params[1]
                            "remove" -> pending.remove(params[0])
                            "apply" -> { values.clear(); values.putAll(pending) }
                            else -> error("Unexpected editor operation: $op")
                        }
                        proxy
                    }
                }
                else -> error("Unexpected preference read: $method")
            }
        } as SharedPreferences
    }
}
