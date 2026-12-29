package com.icar03.localvoice.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable

/** Static background. Shaders change only when the window bounds change. */
internal class GlacierBackground(private val voice: Boolean) : Drawable() {
    private val layers = Array(2) { Paint(Paint.DITHER_FLAG) }

    override fun onBoundsChange(bounds: Rect) {
        if (bounds.isEmpty) return
        val clamp = Shader.TileMode.CLAMP
        layers[0].color = Ink.canvas
        layers[1].shader = RadialGradient(if (voice) .30f else .10f, if (voice) .43f else 0f,
            .5f, Ink.glow, Ink.clear, clamp)
    }

    override fun draw(canvas: Canvas) {
        if (bounds.isEmpty) return
        canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        canvas.scale(bounds.width().toFloat(), bounds.height().toFloat())
        canvas.drawRect(0f, 0f, 1f, 1f, layers[0])
        canvas.scale(1f, 1f / .86f)
        canvas.drawRect(0f, 0f, 1f, .86f, layers[1])
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) {
        layers.forEach { it.alpha = alpha }
        invalidateSelf()
    }

    override fun setColorFilter(filter: ColorFilter?) {
        layers.forEach { it.colorFilter = filter }
        invalidateSelf()
    }

    @Deprecated("Drawable opacity is ignored on newer Android versions")
    override fun getOpacity() = if (layers[0].alpha == 255) PixelFormat.OPAQUE else PixelFormat.TRANSLUCENT
}
