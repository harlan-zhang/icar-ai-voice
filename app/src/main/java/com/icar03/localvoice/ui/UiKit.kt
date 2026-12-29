package com.icar03.localvoice.ui

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.StateListAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.PathInterpolator
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import com.icar03.localvoice.R
import com.icar03.localvoice.model.VoiceShortcut
import kotlin.math.roundToInt

internal object Ink {
    val canvas = 0xFF0B1220.toInt()
    val rail = 0xFF132033.toInt()
    val panel = 0xFF18273A.toInt()
    val key = 0xFF22354D.toInt()
    const val line = 0x26FFFFFF
    val primary = 0xFFF2F9FF.toInt()
    val muted = 0xFF9FB5C9.toInt()
    val mint = 0xFF6BE6FA.toInt()
    val active = 0xFF1D435C.toInt()
    val blue = 0xFF539BFF.toInt()
    val rose = 0xFFE19BF8.toInt()
    val amber = 0xFFFFCA89.toInt()
    val onAccent = 0xFF071622.toInt()
    const val glassEdge = 0x28FFFFFF
}

internal fun Int.withAlpha(alpha: Int) = (this and 0xFFFFFF) or (alpha shl 24)

internal val Context.screenWidth get() = resources.configuration.screenWidthDp
internal val Context.screenHeight get() = resources.configuration.screenHeightDp
internal val Context.wide get() = screenWidth >= 640 && screenWidth > screenHeight
internal val Context.compact get() = screenHeight < 520 || screenWidth < 900
internal val Context.inset get() = if (compact) 14 else (screenWidth / 50).coerceIn(20, 36)
internal val Context.bodySp get() = if (compact) 16 else if (screenWidth >= 1400) 20 else 18
internal val Context.noteSp get() = bodySp - 1
internal val Context.keySize get() = if (compact) 48 else 56
internal fun Context.dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()
internal fun Context.shape(fill: Int, radius: Int = 16, stroke: Int? = null) = GradientDrawable().apply {
    orientation = GradientDrawable.Orientation.TL_BR
    val edge = when (fill) {
        Ink.mint -> {
            colors = intArrayOf(Ink.mint, Ink.blue)
            null
        }
        Ink.active -> {
            colors = intArrayOf(0xFF21516B.toInt(), Ink.active.withAlpha(211))
            Ink.mint
        }
        Ink.panel -> {
            colors = intArrayOf(0x20D5ECFF, 0x0EA9D9FF)
            Ink.glassEdge
        }
        Ink.rail, Ink.key -> {
            colors = intArrayOf(if (fill == Ink.rail) 0xEB1C3047.toInt() else 0xDA2C445F.toInt(), fill.withAlpha(212))
            Ink.line
        }
        else -> {
            setColor(fill)
            null
        }
    }
    cornerRadius = dp(radius).toFloat()
    (stroke ?: edge)?.let { setStroke(dp(1), it) }
}

internal fun <T : View> T.pad(x: Int, y: Int = x) = apply {
    setPadding(context.dp(x), context.dp(y), context.dp(x), context.dp(y))
}

internal fun Context.column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
internal fun Context.row() = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
}
internal fun Context.panel() = column().apply { background = shape(Ink.panel, 22) }.pad(inset)

internal fun Context.iconTray(symbol: Int, tone: Int, size: Int) = icon(symbol, tone).apply {
    background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
        intArrayOf(tone.withAlpha(55), tone.withAlpha(15))).apply {
        shape = GradientDrawable.OVAL
        setStroke(dp(1), tone.withAlpha(56))
    }
    pad(size / 5)
}

internal fun LinearLayout.put(
    child: View,
    width: Int = if (orientation == LinearLayout.VERTICAL) MATCH_PARENT else WRAP_CONTENT,
    height: Int = WRAP_CONTENT,
    gap: Int = 0,
    weight: Float = 0f,
) {
    fun size(value: Int) = if (value < 0) value else context.dp(value)
    addView(child, LinearLayout.LayoutParams(size(width), size(height), weight).apply {
        if (orientation == LinearLayout.HORIZONTAL) marginStart = context.dp(gap)
        else topMargin = context.dp(gap)
    })
}

internal fun LinearLayout.flex(child: View, gap: Int = 0, weight: Float = 1f, fill: Boolean = false) {
    if (orientation == LinearLayout.VERTICAL) put(child, MATCH_PARENT, 0, gap, weight)
    else put(child, 0, if (fill) MATCH_PARENT else WRAP_CONTENT, gap, weight)
}

internal fun LinearLayout.rule(gap: Int = 0) {
    put(View(context).apply { setBackgroundColor(Ink.line) }, height = 1, gap = gap)
}

internal fun Context.scroll(child: View) = ScrollView(this).apply {
    isFillViewport = true
    isScrollbarFadingEnabled = false
    overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
    addView(child, MATCH_PARENT, WRAP_CONTENT)
}

internal fun Context.sideScroll(child: View, selected: View? = null) = HorizontalScrollView(this).apply {
    isHorizontalScrollBarEnabled = false
    addView(child, WRAP_CONTENT, WRAP_CONTENT)
    if (selected != null) post { scrollTo(selected.left - (width - selected.width) / 2, 0) }
}

internal fun Context.label(
    value: String, sp: Int = bodySp, color: Int = Ink.primary, bold: Boolean = false,
) = TextView(this).apply {
    text = value
    setTextColor(color)
    textSize = sp.toFloat()
    includeFontPadding = false
    if (bold) typeface = Typeface.DEFAULT_BOLD
    setLineSpacing(0f, 1.12f)
}

internal fun Context.note(value: String, color: Int = Ink.muted) = label(value, noteSp, color)
internal fun TextView.limit(lines: Int = 1) = apply {
    maxLines = lines
    ellipsize = TextUtils.TruncateAt.END
}

internal fun Context.icon(id: Int, tint: Int = Ink.mint) = ImageView(this).apply {
    setImageResource(id)
    setColorFilter(tint)
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
}

internal fun TextView.leading(id: Int, tint: Int, size: Int = 20) {
    val icon = context.getDrawable(id)!!.mutate()
    icon.setTint(tint)
    icon.setBounds(0, 0, context.dp(size), context.dp(size))
    setCompoundDrawablesRelative(icon, null, null, null)
    compoundDrawablePadding = context.dp(9)
}

internal fun <T : View> T.tappable(fill: Int, radius: Int = 14, action: () -> Unit) = apply {
    val mask = context.shape(Color.WHITE, radius)
    val states = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), context.shape(fill, radius, Ink.primary))
        addState(intArrayOf(), context.shape(fill, radius))
    }
    background = RippleDrawable(ColorStateList.valueOf(0x32FFFFFF), states, mask)
    minimumHeight = context.dp(context.keySize)
    minimumWidth = context.dp(context.keySize)
    isFocusable = true
    setOnClickListener { action() }
    fun scale(to: Float, ms: Long) = ObjectAnimator.ofPropertyValuesHolder(
        this, PropertyValuesHolder.ofFloat(View.SCALE_X, to), PropertyValuesHolder.ofFloat(View.SCALE_Y, to)
    ).apply {
        duration = ms
        interpolator = PathInterpolator(0.23f, 1f, 0.32f, 1f)
    }
    stateListAnimator = StateListAnimator().apply {
        addState(intArrayOf(android.R.attr.state_pressed), scale(0.97f, 80))
        addState(intArrayOf(), scale(1f, 150))
    }
}

internal fun Context.button(
    title: String, fill: Int = Ink.key, symbol: Int = 0,
    tint: Int = if (fill == Ink.mint || fill == Ink.amber) Ink.onAccent else Ink.primary,
    click: () -> Unit,
) = Button(this).apply {
    isAllCaps = false
    text = title
    setTextColor(tint)
    textSize = (bodySp - 1).toFloat()
    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    includeFontPadding = false
    if (symbol != 0) leading(symbol, tint)
    elevation = 0f
}.tappable(fill, 17, click).pad(if (compact) 10 else 16, 10)

internal fun Context.field(placeholder: String, value: String = "") = EditText(this).apply {
    setSingleLine()
    textSize = bodySp.toFloat()
    setTextColor(Ink.primary)
    setHintTextColor(Ink.muted)
    background = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), shape(Ink.canvas, 16, Ink.mint))
        addState(intArrayOf(), shape(Ink.canvas.withAlpha(176), 16, Ink.line))
    }
    minimumHeight = dp(keySize)
    hint = placeholder
    setText(value)
}.pad(14, 10)

private fun checkedColors(off: Int, on: Int) = ColorStateList(
    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(on, off)
)

internal fun Context.check(title: String, checked: Boolean = false) = CheckBox(this).apply {
    text = title
    textSize = (bodySp - 1).toFloat()
    setTextColor(Ink.primary)
    buttonTintList = checkedColors(Ink.muted, Ink.mint)
    isChecked = checked
    minimumHeight = dp(keySize)
}.pad(8, 8)

internal fun Context.toggle(title: String, checked: Boolean, update: (Boolean) -> Unit) = Switch(this).apply {
    text = title
    textSize = bodySp.toFloat()
    setTextColor(Ink.primary)
    switchPadding = dp(14)
    thumbTintList = checkedColors(Ink.muted, Ink.mint)
    trackTintList = checkedColors(Ink.line, Ink.blue.withAlpha(158))
    isChecked = checked
    minimumHeight = dp(56)
    setOnCheckedChangeListener { _, value -> update(value) }
}.pad(0, 8)

internal fun Context.titleRow(title: String, action: View? = null) = row().apply {
    flex(label(title, bodySp + 4, bold = true))
    if (action != null) put(action, gap = 8)
}

internal val VoiceShortcut.visual: Pair<Int, Int>
    get() = when (actions.firstOrNull()?.type) {
        "wiper_front", "wiper_rear", "fog_light_rear" -> R.drawable.ic_rain to Ink.blue
        "hvac_temp", "seat_heat", "steering_heat" -> R.drawable.ic_sun to Ink.amber
        "hvac_fan", "window", "hvac_recirc" -> R.drawable.ic_wind to Ink.mint
        else -> R.drawable.ic_scenes to Ink.mint
    }
