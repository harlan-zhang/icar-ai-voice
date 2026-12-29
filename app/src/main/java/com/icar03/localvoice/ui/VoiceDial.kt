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

internal enum class DialState(val key: Int, val edge: Int) {
    IDLE(Ink.mint, Ink.mint),
    LISTENING(Ink.mint, Ink.rose),
    SPEAKING(Ink.amber, 0xFF908CFF.toInt()),
    UNBOUND(Ink.muted, Ink.muted),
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

// The largest listening ribbon reaches 2.17 radii horizontally and 1.62 vertically.
internal fun dialRadius(width: Int, height: Int) = min(height * .276f, width * .226f)

/** 以球体半径 100 为绘制单位。只在状态改变或收到收音帧时更新，不启动动画循环。 */
internal class VoiceDial(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val disk = Path().apply { addCircle(0f, 0f, 100f, Path.Direction.CW) }
    private val wave = Path()
    private var state = DialState.IDLE
    private var glass = Glass(state)
    private var level = 0f
    private var phase = 0f

    private class Glass(state: DialState) {
        private val key = state.key
        private val edge = state.edge
        private val clamp = Shader.TileMode.CLAMP
        private fun glow(x: Float, y: Float, r: Float, vararg colors: Int) =
            RadialGradient(x, y, r, colors, null, clamp)

        val floor = glow(0f, 0f, 118f, key.withAlpha(121), edge.withAlpha(30), key.withAlpha(0))
        val halo = glow(0f, 0f, 162f, key.withAlpha(179), key.withAlpha(43), key.withAlpha(0))
        val ribbon = LinearGradient(-180f, 0f, 180f, 0f, intArrayOf(edge.withAlpha(0), edge, key, key.withAlpha(0)),
            floatArrayOf(0f, .22f, .74f, 1f), clamp)
        val layers = arrayOf(
            glow(-53f, -70f, 148f, 0xFFEFFFFF.toInt(), edge.withAlpha(201), edge.withAlpha(0)),
            glow(66f, 69f, 121f, key, key.withAlpha(135), key.withAlpha(0)),
            glow(-8f, 20f, 116f, 0x8806142F.toInt(), 0x390B243D, Color.TRANSPARENT),
            glow(0f, 0f, 100f, key.withAlpha(0), key.withAlpha(0), key.withAlpha(4), key.withAlpha(16), key.withAlpha(161)),
            RadialGradient(0f, 0f, 100f, intArrayOf(0x00FFFFFF, 0x0CFFFFFF, 0x98FFFFFF.toInt()),
                floatArrayOf(.83f, .9524f, 1f), clamp),
        )
        val reflection = LinearGradient(0f, -100f, 0f, 20f,
            intArrayOf(0x9CFFFFFF.toInt(), 0x19FFFFFF, 0x02FFFFFF), floatArrayOf(0f, .68f, 1f), clamp)
        val top = glow(-5f, -139f, 24f, 0xEEFFFFFF.toInt(), 0x29FFFFFF, 0x00FFFFFF)
        val bottom = glow(5f, 157f, 38f, 0xBDFFFFFF.toInt(), 0x1AFFFFFF, 0x00FFFFFF)
    }

    fun setState(next: DialState) {
        if (state == next) return
        state = next
        glass = Glass(next)
        level = if (state == DialState.SPEAKING) .32f else 0f
        phase = 0f
        invalidate()
    }

    fun setLevel(rms: Float) {
        if (state != DialState.LISTENING || !rms.isFinite()) return
        level = level * .45f + (rms * 4.2f).coerceIn(0f, 1f) * .55f
        phase = (phase + .06f) % (2 * PI).toFloat()
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        val radius = dialRadius(width, height)
        if (radius <= 0f) return
        canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(radius / 100f, radius / 100f)
        paint.style = Paint.Style.FILL
        paint.alpha = 255
        canvas.save()
        canvas.translate(0f, 133.5f)
        canvas.scale(1f, .145f)
        paint.shader = glass.floor
        canvas.drawCircle(0f, 0f, 118f, paint)
        canvas.restore()
        paint.shader = glass.halo
        canvas.drawCircle(0f, 0f, 162f, paint)
        paint.shader = glass.ribbon
        paint.style = Paint.Style.STROKE
        if (state == DialState.LISTENING) drawWaves(canvas) else drawOrbits(canvas)
        val pulse = 1f + level * .055f
        canvas.scale(pulse, pulse)
        drawGlass(canvas)
        drawSymbol(canvas)
        canvas.restore()
    }

    private fun drawOrbits(canvas: Canvas) {
        paint.strokeWidth = .9f
        repeat(4) { j ->
            val x = 106f + 4.7f * j + 27f * level
            val y = 103f + 3.2f * j + 16f * level
            paint.alpha = ((.32f - j * .048f) * if (state == DialState.UNBOUND) 133 else 255).toInt()
            canvas.save()
            canvas.rotate(j * 45.84f)
            canvas.drawOval(-x, -y, x, y, paint)
            canvas.restore()
        }
    }

    // Precompute the angular terms so an audio frame only needs four trig calls per ribbon.
    private companion object {
        const val STEPS = 180
        fun samples(f: (Double) -> Double) = FloatArray(STEPS) { f(it * 2.0 * PI / STEPS).toFloat() }
        val unitX = samples { cos(it) }
        val unitY = samples { sin(it) }
        val sin4 = samples { sin(4 * it) }
        val cos4 = samples { cos(4 * it) }
        val sin7 = samples { sin(7 * it) }
        val cos7 = samples { cos(7 * it) }
    }

    private fun drawWaves(canvas: Canvas) {
        paint.strokeWidth = .6f
        repeat(24) { j ->
            val u = j / 24f
            val base = 100f + u * (36f * level + 9f)
            val a = 2f * phase + 4f * u
            val b = 3f * phase + 3f * u
            val s4 = sin(a) * level * 11f
            val c4 = cos(a) * level * 11f
            val s7 = sin(b) * level * 7.2f
            val c7 = cos(b) * level * 7.2f
            val stretch = 1f + u * .36f
            wave.rewind()
            for (i in 0 until STEPS) {
                val r = base + sin4[i] * c4 + cos4[i] * s4 + cos7[i] * c7 + sin7[i] * s7
                if (i == 0) wave.moveTo(r * stretch, 0f) else wave.lineTo(unitX[i] * r * stretch, unitY[i] * r)
            }
            wave.close()
            paint.alpha = ((.21f + .45f * u) * 255).toInt()
            canvas.drawPath(wave, paint)
        }
    }

    private fun drawGlass(canvas: Canvas) {
        paint.style = Paint.Style.FILL
        paint.shader = null
        paint.color = if (state == DialState.UNBOUND) 0xFF29303B.toInt() else 0xFF153041.toInt()
        canvas.drawCircle(0f, 0f, 100f, paint)
        for (layer in glass.layers) {
            paint.shader = layer
            canvas.drawCircle(0f, 0f, 100f, paint)
        }
        canvas.save()
        canvas.clipPath(disk)
        canvas.rotate(-44.7f + 2.3f * sin(phase))
        paint.shader = glass.reflection
        canvas.drawOval(-76f, -94f, 76f, 22f, paint)
        canvas.scale(1f, .56f)
        paint.shader = glass.top
        canvas.drawCircle(-5f, -139f, 24f, paint)
        paint.shader = glass.bottom
        canvas.drawCircle(5f, 157f, 38f, paint)
        canvas.restore()
    }

    private fun drawSymbol(canvas: Canvas) {
        paint.shader = null
        paint.color = 0xFFF4FDFF.toInt()
        when (state) {
            DialState.SPEAKING -> {
                canvas.drawRoundRect(-23.4f, -32f, -6f, 32f, 8.7f, 8.7f, paint)
                canvas.drawRoundRect(6f, -32f, 23.4f, 32f, 8.7f, 8.7f, paint)
            }
            DialState.UNBOUND -> {
                canvas.translate(69f, 70f)
                paint.color = Ink.mint
                canvas.drawRoundRect(-36f, -25f, 36f, 25f, 25f, 25f, paint)
                paint.color = Ink.canvas
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 3.8f
                canvas.drawRoundRect(-36f, -25f, 36f, 25f, 25f, 25f, paint)
                canvas.rotate(-43f)
                canvas.drawRoundRect(-18f, -7.2f, -1.2f, 7.2f, 7.1f, 7.1f, paint)
                canvas.drawRoundRect(1.2f, -7.2f, 18f, 7.2f, 7.1f, 7.1f, paint)
                canvas.drawLine(-6f, 0f, 6f, 0f, paint)
            }
            DialState.IDLE, DialState.LISTENING -> {
                canvas.drawRoundRect(-17.5f, -44f, 17.5f, 13f, 17.5f, 17.5f, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 6.8f
                canvas.drawArc(-28.6f, -32.1f, 28.6f, 25.1f, 180f, -180f, false, paint)
                canvas.drawLine(0f, 26f, 0f, 43.4f, paint)
                canvas.drawLine(-15f, 43.4f, 15f, 43.4f, paint)
            }
        }
    }
}
