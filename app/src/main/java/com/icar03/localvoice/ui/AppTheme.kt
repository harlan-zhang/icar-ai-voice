package com.icar03.localvoice.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.view.View
import android.view.Window
import java.time.LocalTime

internal enum class ThemeMode(val title: String) {
    AUTO("自动（按时间）"), DAY("日间原厂浅色"), NIGHT("夜间冰川深色");

    fun isDay(time: LocalTime) = when (this) {
        AUTO -> resolveDayTheme(time.hour, time.minute)
        DAY -> true
        NIGHT -> false
    }
}

internal fun resolveDayTheme(hour: Int, minute: Int): Boolean =
    hour * 60 + minute in (6 * 60 + 30) until (18 * 60 + 30)

// Figma 1:145 · semantic colors in Android ARGB order.
internal class Palette(val day: Boolean) {
    val canvas = if (day) 0xFFF2F6FB.toInt() else 0xFF09111E.toInt()
    val card = if (day) 0xFFFFFFFF.toInt() else 0xFF121E30.toInt()
    val secondary = if (day) 0xFFEBF1F8.toInt() else 0xFF18273D.toInt()
    val rail = if (day) 0xFFFCFDFF.toInt() else 0xFF0F1929.toInt()
    val selected = if (day) 0xFFE0F2FE.toInt() else 0xFF16334A.toInt()
    val ink = if (day) 0xFF0F172A.toInt() else 0xFFF1F7FF.toInt()
    val muted = if (day) 0xFF64748B.toInt() else 0xFF8FA6BE.toInt()
    val action = if (day) 0xFF036BB1.toInt() else 0xFF69DFF9.toInt()
    val from = if (day) 0xFF0284C7.toInt() else 0xFF5BE2F8.toInt()
    val to = if (day) 0xFF2563EB.toInt() else 0xFF3B82F6.toInt()
    val onAction = if (day) 0xFFFFFFFF.toInt() else 0xFF061A33.toInt()
    val ready = if (day) 0xFF0F997F.toInt() else 0xFF47DDB6.toInt()
    val success = if (day) 0xFF07735F.toInt() else 0xFF59DAB6.toInt()
    val mint = if (day) 0xFFE4F8F2.toInt() else 0xFF123939.toInt()
    val sun = if (day) 0xFFC7710D.toInt() else 0xFFFFC071.toInt()
    val honey = if (day) 0xFFFFF2DC.toInt() else 0xFF3A2B20.toInt()
    val danger = if (day) 0xFFC34151.toInt() else 0xFFFF8A93.toInt()
    val rose = if (day) 0xFFFFF0F2.toInt() else 0xFF361E2B.toInt()
    val blue = if (day) 0xFF226BE4.toInt() else 0xFF72ABFF.toInt()
    val sky = if (day) 0xFFE7F1FF.toInt() else 0xFF192F50.toInt()
    val shadow = if (day) 0x0F234D83.toInt() else 0x42030812.toInt()
    val glow = if (day) 0x388CD9FF.toInt() else 0x2E0B82BD.toInt()
    val clear = if (day) 0x0059C9FA.toInt() else 0x000B82BD.toInt()
    val wash = if (day) 0xFFF6FAFF.toInt() else 0xFF152337.toInt()
    val white = 0xFFFFFFFF.toInt()
    val line = muted.withAlpha(36)
}

internal val Ink get() = AppTheme.palette

/** The activity and the overlay share one clock while either surface is visible. */
internal object AppTheme {
    val day = Palette(true)
    val night = Palette(false)
    var palette = night
        private set
    private var mode = ThemeMode.AUTO
    private val listeners = mutableSetOf<() -> Unit>()
    private val clock = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (mode == ThemeMode.AUTO) apply(mode)
        }
    }

    fun apply(value: ThemeMode) {
        mode = value
        val next = if (mode.isDay(LocalTime.now())) day else night
        if (palette === next) return
        palette = next
        listeners.toList().forEach { it() }
    }

    fun observe(context: Context, refresh: () -> Unit): () -> Unit {
        val app = context.applicationContext
        if (listeners.isEmpty()) {
            app.registerReceiver(clock, IntentFilter(Intent.ACTION_TIME_TICK).apply {
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
            })
        }
        listeners.add(refresh)
        return {
            if (listeners.remove(refresh) && listeners.isEmpty()) app.unregisterReceiver(clock)
        }
    }
}

@Suppress("DEPRECATION")
internal fun Window.themeBars() {
    statusBarColor = Ink.canvas
    navigationBarColor = Ink.rail
    val light = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
    decorView.systemUiVisibility = if (Ink.day) decorView.systemUiVisibility or light
        else decorView.systemUiVisibility and light.inv()
}
