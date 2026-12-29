package com.icar03.localvoice.ui

import android.content.Context
import android.view.ViewGroup

/** Wrap badges at the measured pane width, including when a single phrase spans multiple lines. */
internal class BadgeFlow @JvmOverloads constructor(context: Context, gapDp: Int = 10) : ViewGroup(context) {
    private val gap = context.dp(gapDp)

    override fun generateDefaultLayoutParams() = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val childWidth = MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST)
        val childHeight = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        for (i in 0 until childCount) getChildAt(i).measure(childWidth, childHeight)
        setMeasuredDimension(width, resolveSize(rows(width, false), heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        rows(r - l, true)
    }

    private fun rows(width: Int, layout: Boolean): Int {
        var x = 0
        var y = 0
        var height = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (x > 0 && x + child.measuredWidth > width) {
                x = 0
                y += height + gap
                height = 0
            }
            if (layout) child.layout(x, y, x + child.measuredWidth, y + child.measuredHeight)
            x += child.measuredWidth + gap
            height = maxOf(height, child.measuredHeight)
        }
        return y + height
    }
}
