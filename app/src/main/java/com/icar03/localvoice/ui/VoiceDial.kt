package com.icar03.localvoice.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import com.icar03.localvoice.xiaozhi.ConnectionPhase
import com.icar03.localvoice.xiaozhi.ConnectionSnapshot
import com.icar03.localvoice.xiaozhi.XiaozhiState
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

internal enum class DialState(
    val key: Int, val edge: Int, val depth: Int, val rim: Int, val light: Int,
) {
    IDLE(0xFF4CD7FF.toInt(), 0xFF1D89FE.toInt(), 0xFF2253D9.toInt(), 0xFFACFBFF.toInt(), 0xFFA8F8FF.toInt()),
    LISTENING(0xFF20F2DF.toInt(), 0xFF05B7CD.toInt(), 0xFF087AC4.toInt(), 0xFFA6FFF9.toInt(), 0xFF98FFF2.toInt()),
    SPEAKING(0xFF83B9FF.toInt(), 0xFF616FF8.toInt(), 0xFF4142BF.toInt(), 0xFFB7FDFF.toInt(), 0xFFD4E9FF.toInt()),
    UNBOUND(0xFFD2F5FF.toInt(), 0xFFA0DBFF.toInt(), 0xFF609FE6.toInt(), 0xFFE8FDFF.toInt(), 0xFFF4FDFF.toInt()),
}

internal val ConnectionSnapshot.dialState: DialState
    get() = when (phase) {
        ConnectionPhase.UNBOUND, ConnectionPhase.ACTIVATING -> DialState.UNBOUND
        ConnectionPhase.ONLINE -> when (sessionState) {
            XiaozhiState.LISTENING -> DialState.LISTENING
            XiaozhiState.SPEAKING -> DialState.SPEAKING
            else -> DialState.IDLE
        }
        else -> DialState.IDLE
    }

// Figma 1:325 uses a 212 px lens inside a 304 px optical field.
internal fun dialRadius(width: Int, height: Int, overlayMode: Boolean = false) =
    min(width, height) * (if (overlayMode) .36f else 106f / 304f)

internal class VoiceDial @JvmOverloads constructor(context: Context, private val overlayMode: Boolean = false) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val wave = Path()
    private val link = requireNotNull(context.getDrawable(com.icar03.localvoice.R.drawable.ic_link)).mutate().apply {
        setBounds(189, 202, 213, 226)
        setTint(0xFF226BE4.toInt())
    }
    private val gloss = Path().apply {
        moveTo(12f, 85f)
        cubicTo(22f, 26f, 81f, -5f, 135f, 14f)
        cubicTo(176f, 27f, 195f, 55f, 195f, 83f)
        cubicTo(146f, 51f, 81f, 89f, 12f, 85f)
        close()
    }
    private val glint = Path().apply {
        moveTo(22f, 60f)
        cubicTo(57f, 0f, 136f, -4f, 178f, 48f)
        cubicTo(132f, 4f, 65f, 10f, 22f, 60f)
        close()
    }
    private val refraction = Path().apply {
        moveTo(7f, 116f)
        cubicTo(31f, 202f, 144f, 225f, 199f, 134f)
        cubicTo(174f, 222f, 31f, 238f, 7f, 116f)
        close()
    }
    private var state = DialState.IDLE
    private var optics = Optics(state)
    private var level = 0f
    private var phase = 0f

    private class Optics(state: DialState) {
        private val clamp = Shader.TileMode.CLAMP
        private val a = state.key
        private val b = state.edge
        val halo = RadialGradient(152f, 152f, 152f,
            intArrayOf(b.withAlpha(87), a.withAlpha(61), a.withAlpha(26), state.light.withAlpha(0)),
            floatArrayOf(0f, .62f, .82f, 1f), clamp)
        val floor = RadialGradient(0f, 0f, 114f, intArrayOf(b.withAlpha(66), b.withAlpha(26), a.withAlpha(0)),
            floatArrayOf(0f, .55f, 1f), clamp)
        val rings = LinearGradient(18f, 122f, 286f, 171f,
            intArrayOf(a.withAlpha(31), a.withAlpha(148), a.withAlpha(20)), null, clamp)
        val ribbon = LinearGradient(0f, 152f, 304f, 152f, 0xFFE19BF8.toInt(), a, clamp)
        val lens = arrayOf(
            RadialGradient(106f, 106f, 107.3f, intArrayOf(a, b, state.depth, b, state.rim, 0xCCFFFFFF.toInt()),
                floatArrayOf(0f, .40f, .79f, .91f, .98f, 1f), clamp),
            RadialGradient(63.7f, 17f, 163.3f, intArrayOf(0xCCFFFFFF.toInt(), state.light.withAlpha(128), a.withAlpha(0)),
                floatArrayOf(0f, .42f, 1f), clamp),
            RadialGradient(144.3f, 212f, 112.4f, intArrayOf(state.rim, a.withAlpha(224), b.withAlpha(0)),
                floatArrayOf(0f, .42f, 1f), clamp),
        )
        val gloss = LinearGradient(0f, 8.42f, 0f, 85.3f,
            intArrayOf(0xC2FFFFFF.toInt(), 0x3DFFFFFF, 0x05FFFFFF), floatArrayOf(0f, .57f, 1f), clamp)
        val glint = LinearGradient(0f, 11.8f, 0f, 60f,
            intArrayOf(0x1AFFFFFF, Color.WHITE, 0x1AFFFFFF), floatArrayOf(0f, .42f, 1f), clamp)
        val reflection = LinearGradient(0f, 116f, 0f, 204f,
            intArrayOf(0x00FFFFFF, state.rim.withAlpha(222), 0x1AFFFFFF), floatArrayOf(0f, .6f, 1f), clamp)
    }

    fun setState(next: DialState) {
        if (state == next) return
        state = next
        optics = Optics(next)
        level = 0f
        phase = 0f
        invalidate()
    }

    fun setLevel(rms: Float) {
        if (state != DialState.LISTENING || !rms.isFinite()) return
        level = level * .45f + (rms * 4.2f).coerceIn(0f, 1f) * .55f
        phase = (phase + .12f) % (2 * PI).toFloat()
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        val scale = dialRadius(width, height) / 106f
        if (scale <= 0f) return
        canvas.save()
        canvas.translate(width / 2f - 152f * scale, height / 2f - 152f * scale)
        canvas.scale(scale, scale)
        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        paint.shader = optics.halo
        if (overlayMode && !Ink.day) paint.alpha = 210
        canvas.drawCircle(152f, 152f, 152f, paint)
        paint.alpha = 255
        canvas.save()
        canvas.translate(152f, 251f)
        canvas.scale(1f, 22f / 114f)
        paint.shader = optics.floor
        canvas.drawCircle(0f, 0f, 114f, paint)
        canvas.restore()
        if (state == DialState.SPEAKING || state == DialState.LISTENING) rings(canvas)
        // Enlarge only the lens and glyph. Keep the full-amplitude wave and halo inside 304 units.
        if (overlayMode) {
            val zoom = dialRadius(width, height, true) / (106f * scale)
            canvas.scale(zoom, zoom, 152f, 152f)
        }
        canvas.save()
        canvas.translate(46f, 46f)
        paint.style = Paint.Style.FILL
        paint.alpha = 255
        for (shader in optics.lens) {
            paint.shader = shader
            canvas.drawCircle(106f, 106f, 106f, paint)
        }
        paint.shader = optics.gloss
        canvas.drawPath(gloss, paint)
        paint.shader = optics.glint
        canvas.drawPath(glint, paint)
        paint.shader = optics.reflection
        canvas.drawPath(refraction, paint)
        canvas.restore()
        paint.shader = null
        symbol(canvas)
        canvas.restore()
    }

    private fun rings(canvas: Canvas) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.2f
        paint.shader = optics.rings
        canvas.drawCircle(152f, 152f, 123f, paint)
        canvas.drawCircle(152f, 152f, 133.5f, paint)
        if (level <= 0f) return
        paint.shader = optics.ribbon
        repeat(8) { j ->
            paint.alpha = (level * (165 - 14 * j)).toInt()
            wave.rewind()
            for (i in 0..120) {
                val angle = i * PI / 60
                val r = 120 + j * 2 + level * (10 * sin(4 * angle + phase + j * .4) + 6 * cos(7 * angle - phase))
                val x = (152 + r * cos(angle)).toFloat()
                val y = (152 + r * sin(angle)).toFloat()
                if (i == 0) wave.moveTo(x, y) else wave.lineTo(x, y)
            }
            wave.close()
            canvas.drawPath(wave, paint)
        }
    }

    private fun symbol(canvas: Canvas) {
        paint.color = if (state == DialState.UNBOUND) 0xFF226BE4.toInt() else Color.WHITE
        if (state == DialState.SPEAKING) {
            canvas.drawRoundRect(128f, 122f, 144f, 182f, 8f, 8f, paint)
            canvas.drawRoundRect(160f, 122f, 176f, 182f, 8f, 8f, paint)
            return
        }
        canvas.drawRoundRect(138.2f, 118.3f, 165.8f, 161.5f, 13.8f, 13.8f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 5.5f
        canvas.drawArc(128.7f, 124.6f, 175.3f, 171.2f, 0f, 180f, false, paint)
        canvas.drawLine(152f, 171.2f, 152f, 184.8f, paint)
        canvas.drawLine(141.6f, 184.8f, 162.4f, 184.8f, paint)
        if (state == DialState.UNBOUND) {
            paint.style = Paint.Style.FILL
            paint.color = 0xF5FFFFFF.toInt()
            canvas.drawRoundRect(166f, 197f, 236f, 231f, 17f, 17f, paint)
            link.draw(canvas)
        }
    }
}
