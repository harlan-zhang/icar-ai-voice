package com.icar03.localvoice

import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import com.icar03.localvoice.car.homeOrWork
import com.icar03.localvoice.model.PoiPlace
import com.icar03.localvoice.model.CoordinateSystem
import com.icar03.localvoice.model.ShortcutActionOption
import com.icar03.localvoice.model.VoiceShortcut
import com.icar03.localvoice.ui.*

/** 选择条目只切换详情。执行、编辑、删除分别使用独立按钮。 */
internal fun <T> MainActivity.twoPane(
    items: List<T>,
    selected: T,
    entry: (T, Boolean) -> View,
    detail: (T) -> View,
    select: (T) -> Unit,
    top: View? = null,
): View {
    val split = if (wide) row() else column()
    val menu = if (wide) column() else row()
    var current: View? = null
    items.forEachIndexed { index, item ->
        val active = item == selected
        val key = entry(item, active).tappable(if (active) Ink.active else Ink.panel, 19) {
            if (!active) select(item)
        }
        key.isSelected = active
        if (active) current = key
        menu.put(key, gap = if (index == 0) 0 else 8)
    }
    if (wide) {
        val left = column()
        if (top != null) left.put(top)
        val list = scroll(menu)
        left.flex(list, if (top != null) 14 else 0)
        current?.let { target -> list.post { list.scrollTo(0, target.bottom - list.height) } }
        split.put(left, (screenWidth * if (top == null) 0.20f else 0.235f).toInt().coerceIn(162, 414), -1)
        split.flex(detail(selected), inset, fill = true)
    } else {
        if (top != null) split.put(top)
        split.put(sideScroll(menu, current), gap = if (top != null) 10 else 0)
        split.flex(detail(selected), 12)
    }
    return split
}

private fun MainActivity.listKey(name: String, subtitle: String, symbol: Int, tint: Int, active: Boolean) =
    row().apply {
        pad(if (compact) 10 else 16, if (!wide) 8 else if (compact) 13 else 20)
        val size = if (compact) 34 else 46
        put(iconTray(symbol, tint, size), size, size)
        val title = label(name, bodySp, if (active) Ink.mint else Ink.primary, true).limit(if (wide) 2 else 1)
        if (wide) {
            flex(column().apply {
                put(title)
                put(note(subtitle, if (active) Ink.primary else Ink.muted).limit(), gap = 6)
            }, if (compact) 8 else 12)
            if (active && !compact) put(icon(R.drawable.ic_next), 17, 17, 5)
        } else put(title.apply { maxWidth = dp(168) }, gap = 9)
    }

internal fun MainActivity.scenesPage(): View {
    val scenes = runtime.shortcutManager.getAll()
    val add = button("新增组合", Ink.mint, R.drawable.ic_plus) { editScene(null) }
    if (scenes.isEmpty()) return emptyLibrary("还没有快捷组合", "把多个动作放在一起，点按一次就能执行。", add)
    return twoPane(
        scenes, scenes.firstOrNull { it.id == selectedScene } ?: scenes.first(),
        entry = { scene, active ->
            val (symbol, tone) = scene.visual
            listKey(scene.name, "${scene.actions.size} 项动作", symbol, tone, active)
        },
        detail = { sceneDetails(it) },
        select = { selectedScene = it.id; render() },
        top = add,
    )
}

private fun MainActivity.sceneDetails(scene: VoiceShortcut): View {
    val pane = panel()
    val caps = prefs.vehicleCapabilities
    val body = column()
    val (symbol, tint) = scene.visual
    body.put(detailTitle(scene.name, symbol, tint))
    body.put(note("语音触发词", Ink.muted), gap = inset)
    val phrases = BadgeFlow(this)
    (listOf(scene.name) + scene.triggers).distinct().forEach { phrase ->
        phrases.addView(label(phrase, noteSp, Ink.mint).apply {
            background = shape(Ink.mint.withAlpha(17), 32, Ink.mint.withAlpha(58))
            pad(14, 7)
        })
    }
    body.put(phrases, gap = 9)
    body.rule(inset)
    body.put(note("执行顺序  ·  ${scene.actions.size} 项动作"), gap = 14)
    scene.actions.forEachIndexed { i, action ->
        val available = caps.isActionSupported(action).first
        if (i > 0) body.rule()
        val item = row().pad(0, if (compact) 10 else 14)
        val size = if (compact) 32 else 38
        item.put(label((i + 1).toString().padStart(2, '0'), noteSp - 1, Ink.mint, true).apply {
            gravity = Gravity.CENTER
            background = shape(0x16E0F8FF, size, Ink.line)
        }, size, size)
        item.flex(label(ShortcutActionOption.describeAction(action)), if (compact) 10 else 16)
        if (!available) item.put(note("未配备", Ink.amber).apply {
            background = shape(Ink.amber.withAlpha(20), 12, Ink.amber.withAlpha(68))
            pad(9, 5)
        }, gap = 8)
        body.put(item, gap = 4)
    }
    pane.flex(scroll(body))
    val run = button(if (runtime.isEffectiveDryRun()) "立即演练" else "立即执行", Ink.mint, R.drawable.ic_play) {
        runScene(scene)
    }
    run.isEnabled = scene.actions.isNotEmpty()
    pane.put(tools(run, { editScene(scene) }) {
        confirmDelete(scene.name) {
            selectedScene = null
            runtime.saveShortcutsToDisk(runtime.shortcutManager.getAll().filterNot { it == scene })
        }
    }, gap = 12)
    return pane
}

internal fun MainActivity.placesPage(): View {
    val places = runtime.poiMatcher.getPlaces().withIndex().toList()
    val add = button("新增地点", Ink.mint, R.drawable.ic_plus) { editPlace(null) }
    if (places.isEmpty()) return emptyLibrary("还没有常用地点", "添加目的地和别名，让小智听懂你常用的说法。", add)
    return twoPane(
        places, places.firstOrNull { it.value === selectedPlace } ?: places.first(),
        entry = { (_, place), active ->
            listKey(place.name, place.aliases.joinToString("、").ifBlank { "未设置别名" },
                R.drawable.ic_pin, if (active) Ink.mint else Ink.muted, active)
        },
        detail = { placeDetails(it) },
        select = { selectedPlace = it.value; render() },
        top = add,
    )
}

private fun MainActivity.placeDetails(item: IndexedValue<PoiPlace>): View {
    val place = item.value
    val pane = panel()
    val body = column()
    body.put(detailTitle(place.name, R.drawable.ic_pin, Ink.mint))
    if (place.address.isNotBlank()) body.put(note(place.address), gap = 10)
    val example = place.aliases.firstOrNull() ?: place.name
    val message = column().apply {
        background = shape(Ink.rail)
        pad(inset)
        put(note("可以这样说", Ink.mint).apply { leading(R.drawable.ic_voice, Ink.mint) })
        put(label("“导航去$example”", bodySp + 5, bold = true), gap = 10)
    }
    body.put(message, gap = inset)
    body.put(note("常用别名"), gap = inset)
    body.put(label(place.aliases.joinToString("  /  ").ifBlank { "未设置" }), gap = 6)
    body.rule(inset)
    val mode = when {
        place.homeOrWork != null -> "使用车机高德保存的${place.name}"
        !place.hasCoordinates && prefs.amapWebKey.isNotBlank() -> "优先联网查找坐标"
        !place.hasCoordinates -> "按关键词搜索"
        place.coordinateSystem == CoordinateSystem.WGS84 -> "地图选点 · GPS 坐标"
        else -> "高德坐标"
    }
    body.put(note("高德导航 · $mode"), gap = inset)
    if (place.hasCoordinates) body.put(label(place.coordinateText), gap = 6)
    pane.flex(scroll(body))
    lateinit var go: Button
    go = button("高德导航", Ink.mint, R.drawable.ic_nav) {
        go.isEnabled = false
        go.text = "正在导航…"
        runtime.navigateToPlace(place) { result ->
            if (isDestroyed || isFinishing) return@navigateToPlace
            go.isEnabled = true
            go.text = "高德导航"
            toast(result.getOrElse { "导航发送失败，${it.message}" })
        }
    }
    pane.put(tools(go, { editPlace(item) }) {
        confirmDelete(place.name) {
            val places = runtime.poiMatcher.getPlaces().toMutableList()
            if (!item.isCurrentIn(places)) return@confirmDelete toast("地点已更改，请重新选择")
            places.removeAt(item.index)
            selectedPlace = null
            runtime.savePoisToDisk(places)
        }
    }, gap = 12)
    return pane
}

private fun MainActivity.detailTitle(name: String, symbol: Int, color: Int) = row().apply {
    val size = if (compact) 46 else 62
    put(iconTray(symbol, color, size), size, size)
    flex(label(name, if (compact) 23 else 29, bold = true), 14)
}

private fun MainActivity.tools(primary: View, edit: () -> Unit, delete: () -> Unit) = row().apply {
    flex(primary, weight = 2f)
    flex(button("编辑", click = edit), 9)
    flex(button("删除", Ink.rose.withAlpha(22), tint = Ink.rose, click = delete), 8)
}

private fun MainActivity.confirmDelete(name: String, action: () -> Unit) =
    confirm("确认删除", "要删除「$name」吗？删除后无法恢复。", "删除", action)

private fun MainActivity.emptyLibrary(title: String, sub: String, add: View) = panel().apply {
    gravity = Gravity.CENTER
    put(label(title, bodySp + 4, bold = true), width = -2)
    put(note(sub), width = -2, gap = 10)
    put(add, width = -2, gap = inset)
}
