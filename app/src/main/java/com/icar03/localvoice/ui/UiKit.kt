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

private object Fonts {
    private var regular: Typeface? = null
    private var semibold: Typeface? = null

    @Synchronized
    fun get(context: Context, bold: Boolean): Typeface? {
        (if (bold) semibold else regular)?.let { return it }
        val weight = if (bold) "semibold" else "regular"
        val font = try {
            Typeface.createFromAsset(context.assets, "fonts/noto_sans_sc_$weight.ttf")
        } catch (_: RuntimeException) {
            if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        if (bold) semibold = font else regular = font
        return font
    }
}

internal fun TextView.typography(sp: Int, bold: Boolean = false) {
    typeface = Fonts.get(context, bold)
    textSize = sp.toFloat()
    includeFontPadding = false
    val line = when (sp) {
        14 -> 22
        16 -> if (bold) 24 else 26
        17 -> if (bold) 26 else 28
        20 -> 30
        22 -> 32
        28 -> 40
        else -> sp + 8
    }
    val leading = (line * textSize / sp - paint.fontSpacing).coerceAtLeast(0f)
    setLineSpacing(leading, 1f)
    minHeight = (line * textSize / sp).roundToInt()
}

internal fun Int.withAlpha(alpha: Int) = (this and 0xFFFFFF) or (alpha shl 24)

internal val Context.screenWidth get() = resources.configuration.screenWidthDp
internal val Context.screenHeight get() = resources.configuration.screenHeightDp
internal val Context.wide get() = screenWidth >= 640 && screenWidth > screenHeight
internal val Context.compact get() = screenHeight < 520 || screenWidth < 900
internal val Context.roomy get() = wide && screenWidth >= 1080 && screenHeight >= 720
internal val Context.inset get() = if (compact) 14 else if (roomy) 32 else 20
internal val Context.bodySp get() = if (compact) 16 else 17
internal val Context.noteSp get() = 14
internal val Context.keySize get() = if (compact) 48 else 58
internal fun Context.dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()

internal fun Context.shape(fill: Int, radius: Int = 18, stroke: Int? = null) = GradientDrawable().apply {
    if (fill == Ink.action) {
        orientation = GradientDrawable.Orientation.LEFT_RIGHT
        colors = intArrayOf(Ink.from, Ink.to)
    } else setColor(fill)
    cornerRadius = dp(radius).toFloat()
    stroke?.let { setStroke(dp(1), it) }
}

internal fun <T : View> T.raised() = apply {
    elevation = context.dp(if (Ink.day) 5 else 3).toFloat()
    if (android.os.Build.VERSION.SDK_INT >= 28) {
        outlineAmbientShadowColor = Ink.shadow
        outlineSpotShadowColor = Ink.shadow
    }
}

internal fun <T : View> T.pad(x: Int, y: Int = x) = apply {
    setPadding(context.dp(x), context.dp(y), context.dp(x), context.dp(y))
}

internal fun Context.column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
internal fun Context.row() = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
}
internal fun Context.panel() = column().apply {
    background = shape(Ink.card, 28)
    pad(if (roomy) 36 else inset, inset)
}.raised()

internal fun Context.iconTray(symbol: Int, tone: Int, size: Int) = icon(symbol, tone).apply {
    val fill = when (tone) {
        Ink.blue -> Ink.sky
        Ink.sun -> Ink.honey
        Ink.success -> Ink.mint
        Ink.danger -> Ink.rose
        else -> Ink.selected
    }
    background = shape(fill, size / 3)
    pad((size * .22f).roundToInt())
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
    value: String, sp: Int = bodySp, color: Int = Ink.ink, bold: Boolean = false,
) = TextView(this).apply {
    text = value
    setTextColor(color)
    typography(sp, bold)
}

internal fun Context.note(value: String, color: Int = Ink.muted) = label(value, noteSp, color)
internal fun TextView.limit(lines: Int = 1) = apply {
    maxLines = lines
    ellipsize = TextUtils.TruncateAt.END
}

private fun themedIcon(id: Int) = if (id == R.drawable.ic_brand_mark && !Ink.day) R.drawable.ic_brand_mark_night else id

internal fun Context.icon(id: Int, tint: Int = Ink.action) = ImageView(this).apply {
    setImageResource(themedIcon(id))
    if (id != R.drawable.ic_brand_mark) setColorFilter(tint)
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
}

internal fun TextView.leading(id: Int, tint: Int, size: Int = 20) {
    val icon = context.getDrawable(themedIcon(id))!!.mutate()
    if (id != R.drawable.ic_brand_mark) icon.setTint(tint)
    icon.setBounds(0, 0, context.dp(size), context.dp(size))
    setCompoundDrawablesRelative(icon, null, null, null)
    compoundDrawablePadding = context.dp(9)
}

internal fun <T : View> T.tappable(fill: Int, radius: Int = 18, action: () -> Unit) = apply {
    val mask = context.shape(Color.WHITE, radius)
    val states = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), context.shape(fill, radius, Ink.action))
        addState(intArrayOf(), context.shape(fill, radius))
    }
    background = RippleDrawable(ColorStateList.valueOf(Ink.action.withAlpha(36)), states, mask)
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
    title: String, fill: Int = Ink.secondary, symbol: Int = 0,
    tint: Int = when (fill) {
        Ink.action -> Ink.onAction
        Ink.danger -> Ink.card
        else -> Ink.ink
    },
    click: () -> Unit,
) = Button(this).apply {
    isAllCaps = false
    text = title
    setTextColor(tint)
    typography(bodySp, true)
    if (symbol != 0) leading(symbol, tint)
    elevation = 0f
}.tappable(fill, 18, click).pad(if (compact) 10 else 16, 10)

internal fun Context.field(placeholder: String, value: String = "") = EditText(this).apply {
    setSingleLine()
    typography(16)
    setTextColor(Ink.ink)
    setHintTextColor(Ink.muted)
    background = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), shape(Ink.secondary, 16, Ink.action))
        addState(intArrayOf(), shape(Ink.secondary, 16))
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
    typography(16)
    setTextColor(Ink.ink)
    buttonTintList = checkedColors(Ink.muted, Ink.action)
    isChecked = checked
    minimumHeight = dp(keySize)
}.pad(8, 8)

internal fun Context.toggle(title: String, checked: Boolean, update: (Boolean) -> Unit) = Switch(this).apply {
    text = title
    typography(16)
    setTextColor(Ink.ink)
    switchPadding = dp(14)
    thumbTintList = checkedColors(Ink.white, Ink.white)
    trackTintList = checkedColors(Ink.muted, Ink.to)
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
        "hvac_temp", "seat_heat", "steering_heat" -> R.drawable.ic_sun to Ink.sun
        "hvac_fan", "window", "hvac_recirc" -> R.drawable.ic_wind to Ink.success
        else -> R.drawable.ic_scenes to Ink.action
    }
