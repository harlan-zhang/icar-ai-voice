package com.icar03.localvoice.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.icar03.localvoice.RuntimeUiObserver
import com.icar03.localvoice.VoiceAssistantRuntime
import com.icar03.localvoice.model.ActionExecutionResult
import com.icar03.localvoice.ui.Ink
import com.icar03.localvoice.xiaozhi.ConnectionPhase
import com.icar03.localvoice.xiaozhi.ConnectionSnapshot
import com.icar03.localvoice.xiaozhi.XiaozhiState
import kotlin.math.abs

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

    private var rootView: LinearLayout? = null
    private var micButton: TextView? = null
    private var statusPill: TextView? = null

    private val hidePillRunnable = Runnable {
        statusPill?.visibility = View.GONE
    }

    private val observer = object : RuntimeUiObserver {
        override fun onConnectionSnapshot(snapshot: ConnectionSnapshot) {
            mainHandler.post { applyVisualState(snapshot) }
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
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        startForeground(NOTIF_ID, buildNotification())
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        addOverlayView()
        runtime.addObserver(observer)
        applyVisualState(runtime.supervisor.snapshot)
        isRunning = true
        runtime.notifyOverlayChanged()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        isRunning = false
        runtime.notifyOverlayChanged()
        runtime.removeObserver(observer)
        mainHandler.removeCallbacksAndMessages(null)
        rootView?.let { runCatching { wm.removeView(it) } }
        rootView = null
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        val ch = NotificationChannel(CHANNEL_ID, "iCAR 小智悬浮麦", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("iCAR 小智语音就绪")
            .setContentText("点击悬浮麦或双击/长按方向盘语音键说话")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .build()
    }

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        v.toFloat(),
        resources.displayMetrics,
    ).toInt()

    private fun addOverlayView() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val pill = TextView(this).apply {
            setTextColor(Ink.primary)
            textSize = 16f
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Ink.key, Ink.rail)).apply {
                cornerRadius = dp(22).toFloat()
                setStroke(dp(1), Ink.glassEdge)
            }
            maxWidth = dp(320)
            visibility = View.GONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            // Top-left edge near the steering wheel right hand on iCAR 03
            gravity = Gravity.TOP or Gravity.START
            x = dp(18)
            y = dp(120)
        }

        val btn = object : TextView(this) {
            private var downX = 0f
            private var downY = 0f
            private var startX = 0
            private var startY = 0
            private var dragged = false

            override fun onTouchEvent(event: MotionEvent): Boolean = when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = params.x
                    startY = params.y
                    dragged = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).toInt()
                    val dy = (event.rawY - downY).toInt()
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) {
                        dragged = true
                        params.x = (startX + dx).coerceAtLeast(0)
                        params.y = (startY + dy).coerceAtLeast(0)
                        wm.updateViewLayout(container, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragged) {
                        performClick()
                    }
                    true
                }
                else -> false
            }

            override fun performClick(): Boolean {
                super.performClick()
                runtime.triggerVoiceTalk()
                return true
            }
        }.apply {
            isClickable = true
            text = "小智"
            gravity = Gravity.CENTER
            setTextColor(Ink.primary)
            textSize = 16f
            width = dp(60)
            height = dp(60)
            background = makeCircleBg(Ink.mint)
        }

        container.addView(btn)
        container.addView(pill, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { marginStart = dp(8) })

        wm.addView(container, params)
        rootView = container
        micButton = btn
        statusPill = pill
    }

    private fun applyVisualState(snap: ConnectionSnapshot) {
        when {
            snap.phase == ConnectionPhase.ONLINE && snap.sessionState == XiaozhiState.LISTENING -> {
                micButton?.text = "聆听"
                micButton?.background = makeCircleBg(Ink.rose)
                showPill("正在聆听，说完自动回复…", autoHideMs = 0L)
            }
            snap.phase == ConnectionPhase.ONLINE && snap.sessionState == XiaozhiState.SPEAKING -> {
                micButton?.text = "打断"
                micButton?.background = makeCircleBg(Ink.amber)
            }
            snap.phase == ConnectionPhase.ONLINE || snap.phase == ConnectionPhase.READY -> {
                micButton?.text = "小智"
                micButton?.background = makeCircleBg(Ink.mint)
            }
            snap.phase == ConnectionPhase.CONNECTING -> {
                micButton?.text = "连接"
                micButton?.background = makeCircleBg(Ink.blue)
            }
            else -> {
                micButton?.text = "未连"
                micButton?.background = makeCircleBg(Ink.muted)
            }
        }
    }

    private fun makeCircleBg(color: Int): LayerDrawable {
        fun circle(vararg colors: Int) = GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply {
            shape = GradientDrawable.OVAL
        }
        val rim = circle(Color.WHITE, color, Ink.blue, color)
        val body = circle(Ink.key, Ink.rail, Ink.active)
        val inset = dp(2)
        return LayerDrawable(arrayOf(rim, body)).apply { setLayerInset(1, inset, inset, inset, inset) }
    }

    private fun showPill(message: String, autoHideMs: Long = 5000L) {
        mainHandler.post {
            mainHandler.removeCallbacks(hidePillRunnable)
            statusPill?.text = message
            statusPill?.visibility = View.VISIBLE
            if (autoHideMs > 0) {
                mainHandler.postDelayed(hidePillRunnable, autoHideMs)
            }
        }
    }
}
