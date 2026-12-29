package com.icar03.localvoice.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.icar03.localvoice.RuntimeUiObserver
import com.icar03.localvoice.VoiceAssistantRuntime
import com.icar03.localvoice.model.ActionExecutionResult
import com.icar03.localvoice.ui.*
import com.icar03.localvoice.xiaozhi.ConnectionSnapshot
import kotlin.math.roundToInt

internal data class MicPosition(val x: Int, val y: Int, val leftOfBall: Boolean, val pillRoom: Int)

internal fun placeMic(width: Int, height: Int, diameter: Int, x: Int, y: Int): MicPosition {
    val travel = (width - diameter).coerceAtLeast(0)
    val left = x.coerceIn(0, travel)
    val right = travel - left
    return MicPosition(left, y.coerceIn(0, (height - diameter).coerceAtLeast(0)), left > right, maxOf(left, right))
}

/**
 * Draggable floating Push-to-Talk ball that stays above Amap Auto / launcher.
 * Observes VoiceAssistantRuntime cleanly without stealing callbacks from MainActivity.
 */
class FloatingMicService : Service() {

    companion object {
        private const val CHANNEL_ID = "icar_xiaozhi_overlay"
        private const val NOTIF_ID = 4101

        @Volatile
        var isRunning: Boolean = false
            private set

        fun start(context: Context) {
            val intent = Intent(context, FloatingMicService::class.java)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingMicService::class.java))
        }
    }

    private lateinit var wm: WindowManager
    private lateinit var runtime: VoiceAssistantRuntime
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var container: LinearLayout
    private lateinit var handle: FrameLayout
    private lateinit var dial: VoiceDial
    private lateinit var statusPill: TextView
    private lateinit var params: WindowManager.LayoutParams
    private val area = Rect()
    private var diameter = 0
    private var position = MicPosition(0, 0, false, 0)
    private var listeningHint = false

    private val hidePillRunnable = Runnable {
        statusPill.visibility = View.GONE
        listeningHint = false
    }

    private var stopTheme: (() -> Unit)? = null
    private val observer = object : RuntimeUiObserver {
        override fun onConnectionSnapshot(snapshot: ConnectionSnapshot) {
            applyVisualState(snapshot)
        }

        override fun onAudioLevel(rms: Float) {
            dial.setLevel(rms)
        }

        override fun onFloatingMicSizeChanged(sizeDp: Int) {
            resize(sizeDp)
        }

        override fun onSttText(text: String) {
            showPill("「$text」", autoHideMs = 5500L)
        }

        override fun onTtsText(text: String) {
            showPill("小智：$text", autoHideMs = 7000L)
        }

        override fun onExecutionsUpdated(results: List<ActionExecutionResult>) {
            if (results.isEmpty()) return
            val brief = results.joinToString(" · ") { (if (it.ok) "✓" else "✗") + it.message.substringBefore(" [") }
            showPill(brief, autoHideMs = 6500L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        runtime = VoiceAssistantRuntime.get(this)
        AppTheme.apply(runtime.prefs.themeMode)
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        startForeground(NOTIF_ID, buildNotification())
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        addOverlayView()
        stopTheme = AppTheme.observe(this, ::refreshTheme)
        runtime.addObserver(observer)
        applyVisualState(runtime.supervisor.snapshot)
        isRunning = true
        runtime.notifyOverlayChanged()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        isRunning = false
        runtime.notifyOverlayChanged()
        stopTheme?.invoke()
        runtime.removeObserver(observer)
        mainHandler.removeCallbacksAndMessages(null)
        if (::container.isInitialized && container.isAttachedToWindow) wm.removeView(container)
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        val ch = NotificationChannel(CHANNEL_ID, "iCAR 小智悬浮麦", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("iCAR 小智语音就绪")
            .setContentText("点击悬浮麦或使用已设置的方向盘语音键说话")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .build()
    }

    private fun addOverlayView() {
        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        )
        container = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
        }
        dial = VoiceDial(this, overlayMode = true)
        handle = DragHandle().apply {
            addView(dial, FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        }
        statusPill = TextView(this).apply {
            typography(16)
            pad(14, 7)
            layoutDirection = View.LAYOUT_DIRECTION_LOCALE
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
        }
        container.addView(handle, 0, 0)
        container.addView(statusPill)
        refreshTheme()
        resize(runtime.prefs.floatingMicSizeDp)
        wm.addView(container, params)
        container.post { if (container.isAttachedToWindow) restorePosition() }
    }

    private fun refreshTheme() {
        dial.invalidate()
        statusPill.setTextColor(Ink.ink)
        statusPill.background = shape(Ink.card.withAlpha(246), 99)
        statusPill.raised()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::container.isInitialized) {
            statusPill.typography(16)
            resize(runtime.prefs.floatingMicSizeDp)
        }
    }

    private fun resize(sizeDp: Int) {
        diameter = dp(sizeDp)
        handle.layoutParams = handle.layoutParams.apply { width = diameter; height = diameter }
        statusPill.maxLines = if (2 * statusPill.lineHeight + dp(14) <= diameter) 2 else 1
        restorePosition()
    }

    private fun restorePosition() {
        val metrics = resources.displayMetrics
        area.set(0, 0, metrics.widthPixels, metrics.heightPixels)
        if (container.isAttachedToWindow) {
            val visible = Rect()
            container.getWindowVisibleDisplayFrame(visible)
            if (!visible.isEmpty) area.set(visible)
        }
        val saved = runtime.prefs.floatingMicPosition
        moveTo(
            saved?.let { (it.first * (area.width() - diameter)).roundToInt() } ?: dp(18),
            saved?.let { (it.second * (area.height() - diameter)).roundToInt() } ?: dp(120),
        )
    }

    // Anchor the window at the ball. Expanding or hiding a caption must not move the hit target.
    private fun moveTo(x: Int, y: Int) {
        position = placeMic(area.width(), area.height(), diameter, x, y)
        val before = position.leftOfBall
        val direction = if (before) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        if (container.layoutDirection != direction) container.layoutDirection = direction
        val margins = statusPill.layoutParams as LinearLayout.LayoutParams
        val gap = dp(8)
        margins.leftMargin = if (before) 0 else gap
        margins.rightMargin = if (before) gap else 0
        params.gravity = Gravity.TOP or (if (before) Gravity.END else Gravity.START)
        params.x = if (before) area.width() - diameter - position.x else position.x
        params.y = position.y
        val available = (position.pillRoom - gap).coerceIn(0, dp(320))
        if (statusPill.maxWidth != available) statusPill.maxWidth = available
        if (container.isAttachedToWindow) wm.updateViewLayout(container, params)
    }

    private inner class DragHandle : FrameLayout(this@FloatingMicService) {
        private var downX = 0f
        private var downY = 0f
        private var start = position
        private var dragged = false

        init { isClickable = true }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    start = position
                    dragged = false
                }
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    val slop = dp(6)
                    if (dx * dx + dy * dy > slop * slop) dragged = true
                    if (dragged) moveTo(start.x + dx.roundToInt(), start.y + dy.roundToInt())
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        if (!dragged) return performClick()
                        runtime.prefs.floatingMicPosition =
                            position.x.toFloat() / (area.width() - diameter).coerceAtLeast(1) to
                            position.y.toFloat() / (area.height() - diameter).coerceAtLeast(1)
                    }
                }
                MotionEvent.ACTION_CANCEL -> if (dragged) moveTo(start.x, start.y)
            }
            return true
        }

        override fun performClick(): Boolean {
            super.performClick()
            runtime.triggerVoiceTalk()
            if (!runtime.prefs.xiaozhiBound) showPill("请先在 iCAR 智语中绑定小智")
            return true
        }
    }

    private fun applyVisualState(snap: ConnectionSnapshot) {
        val state = snap.dialState
        dial.setState(state)
        handle.contentDescription = when (state) {
            DialState.IDLE -> "点按说话"
            DialState.LISTENING -> "正在聆听，点按结束"
            DialState.SPEAKING -> "小智正在播报，点按打断"
            DialState.UNBOUND -> "小智未绑定"
        }
        if (state == DialState.LISTENING) {
            showPill("正在聆听，说完自动回复…", autoHideMs = 0L)
        } else if (listeningHint || state == DialState.UNBOUND) {
            mainHandler.removeCallbacks(hidePillRunnable)
            hidePillRunnable.run()
        }
    }

    private fun showPill(message: String, autoHideMs: Long = 5000L) {
        mainHandler.removeCallbacks(hidePillRunnable)
        listeningHint = autoHideMs == 0L
        statusPill.text = message
        statusPill.visibility = View.VISIBLE
        if (autoHideMs > 0) mainHandler.postDelayed(hidePillRunnable, autoHideMs)
    }
}
