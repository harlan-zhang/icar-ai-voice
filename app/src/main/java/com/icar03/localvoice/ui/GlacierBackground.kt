package com.icar03.localvoice.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable

/** Static background. Shaders change only when the window bounds change. */
internal class GlacierBackground : Drawable() {
    private val layers = Array(3) { Paint(Paint.DITHER_FLAG) }

    override fun onBoundsChange(bounds: Rect) {
        if (bounds.isEmpty) return
        val clamp = Shader.TileMode.CLAMP
        layers[0].shader = LinearGradient(0f, 0f, .8f, .7f, 0xFF0B1623.toInt(), 0xFF08101D.toInt(), clamp)
        layers[1].shader = RadialGradient(.47f, .75f, .49f, 0x6615526C, 0x0015526C, clamp)
        layers[2].shader = RadialGradient(.95f, .10f, .45f, 0x4D226680, 0x00226680, clamp)
    }

    override fun draw(canvas: Canvas) {
        if (bounds.isEmpty) return
        canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        canvas.scale(bounds.width().toFloat(), bounds.height().toFloat())
        for (paint in layers) canvas.drawRect(0f, 0f, 1f, 1f, paint)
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
