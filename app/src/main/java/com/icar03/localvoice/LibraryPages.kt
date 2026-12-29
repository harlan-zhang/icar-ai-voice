package com.icar03.localvoice

import android.graphics.Color
import android.view.Gravity
import com.icar03.localvoice.map.distanceMeters
import com.icar03.localvoice.map.formatDistance
import com.icar03.localvoice.map.isRecentDeviceFix
import com.icar03.localvoice.map.mapCoordinates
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
        val key = entry(item, active).tappable(if (active) Ink.selected else Color.TRANSPARENT, 18) {
            if (!active) select(item)
        }
        if (wide) key.minimumHeight = dp(if (compact) 56 else 72)
        key.isSelected = active
        if (active) current = key
        menu.put(key, gap = if (index == 0) 0 else 10)
    }
    if (wide) {
        val left = column()
        if (top != null) left.put(top)
        val list = scroll(menu)
        left.flex(list, if (top != null) if (roomy) 24 else 14 else 0)
        current?.let { target -> list.post { list.scrollTo(0, target.bottom - list.height) } }
        split.put(left, if (roomy) 268 else (screenWidth * .235f).toInt().coerceIn(158, 268), -1)
        split.clipChildren = false
        split.flex(detail(selected), if (roomy) 26 else inset, fill = true)
    } else {
        if (top != null) split.put(top)
        split.put(sideScroll(menu, current), gap = if (top != null) 10 else 0)
        split.flex(detail(selected), 12)
    }
    return split
}

private fun MainActivity.listKey(name: String, symbol: Int, active: Boolean) = row().apply {
    pad(if (compact) 12 else 18, 8)
    val tone = if (active) Ink.action else Ink.muted
    put(icon(symbol, tone), 24, 24)
    val title = label(name, bodySp, if (active) Ink.action else Ink.ink, true).limit(if (wide) 2 else 1)
    if (wide) flex(title, if (compact) 10 else 16)
    else put(title.apply { maxWidth = dp(168) }, gap = 9)
}

private fun MainActivity.phrases(values: List<String>) = BadgeFlow(this, 12).apply {
    for (phrase in values.distinct()) {
        addView(label(phrase, 16, bold = true).apply {
            background = shape(Ink.secondary, 99)
            pad(16, 8)
            minimumHeight = dp(40)
        })
    }
}

internal fun MainActivity.scenesPage(): View {
    val scenes = runtime.shortcutManager.getAll()
    val add = button("新增组合", Ink.action, R.drawable.ic_plus) { editScene(null) }
    if (scenes.isEmpty()) return emptyLibrary("还没有快捷组合", "把多个动作放在一起，点按一次就能执行。", add)
    return twoPane(
        scenes, scenes.firstOrNull { it.id == selectedScene } ?: scenes.first(),
        entry = { scene, active ->
            listKey(scene.name, scene.visual.first, active)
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
    val sectionGap = if (roomy) 42 else inset
    body.put(detailTitle(scene.name, symbol, tint, "${scene.actions.size} 项动作"))
    body.put(label("语音触发词", 16, Ink.muted, true), gap = sectionGap)
    body.put(phrases(listOf(scene.name) + scene.triggers), gap = 12)
    body.put(label("执行顺序", 16, Ink.muted, true), gap = sectionGap)
    scene.actions.forEachIndexed { i, action ->
        val available = caps.isActionSupported(action).first
        val item = row().apply { minimumHeight = dp(48) }
        item.put(label((i + 1).toString().padStart(2, '0'), 14, Ink.action, true).apply {
            gravity = Gravity.CENTER
            background = shape(Ink.selected, 99)
        }, 34, 34)
        val description = ShortcutActionOption.describeAction(action)
        val value = description.substringAfter(" · ", "")
        val name = description.substringBefore(" · ")
        val text = if (compact && value.isNotEmpty()) column() else row()
        if (text.orientation == LinearLayout.VERTICAL) text.put(label(name, bodySp, bold = true))
        else text.flex(label(name, bodySp, bold = true))
        if (value.isNotEmpty()) text.put(label(value, 16, Ink.action, true), gap = 4)
        item.flex(text, if (compact) 10 else 16)
        if (!available) item.put(note("未配备", Ink.sun).apply {
            background = shape(Ink.honey, 99)
            pad(9, 5)
        }, gap = 8)
        body.put(item, gap = if (i == 0) 8 else 4)
    }
    pane.flex(scroll(body))
    val run = button(if (runtime.isEffectiveDryRun()) "立即演练" else "立即执行", Ink.action, R.drawable.ic_play) {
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
    val add = button("新增地点", Ink.action, R.drawable.ic_plus) { editPlace(null) }
    if (places.isEmpty()) return emptyLibrary("还没有常用地点", "添加目的地和别名，让小智听懂你常用的说法。", add)
    return twoPane(
        places, places.firstOrNull { it.value === selectedPlace } ?: places.first(),
        entry = { (_, place), active ->
            val icon = when (place.name) {
                "家" -> R.drawable.ic_home
                "公司" -> R.drawable.ic_office
                else -> R.drawable.ic_pin
            }
            listKey(place.name, icon, active)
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
    val gap = if (roomy) 57 else inset
    body.put(detailTitle(place.name, R.drawable.ic_pin, Ink.action, place.address, address = true))
    val example = place.aliases.firstOrNull() ?: place.name
    val message = row().apply {
        background = shape(Ink.wash, 22)
        pad(if (compact) 14 else 28, if (compact) 14 else 26)
        flex(column().apply {
            put(label("语音示例", 14, Ink.action, true).apply { leading(R.drawable.ic_mic, Ink.action) })
            put(label("导航去$example", if (compact) 18 else 22, bold = true), gap = 10)
        })
        if (roomy) put(voicePrint(), 180, 72, 12)
    }
    body.put(message, gap = gap)
    body.put(label("地点别名", 16, Ink.muted, true), gap = gap)
    if (place.aliases.isEmpty()) body.put(note("未设置"), gap = 12)
    else body.put(phrases(place.aliases), gap = 12)
    val mode = when {
        place.homeOrWork != null -> "使用车机高德保存的${place.name}"
        !place.hasCoordinates && prefs.amapWebKey.isNotBlank() -> "优先联网查找坐标"
        !place.hasCoordinates -> "按关键词搜索"
        place.coordinateSystem == CoordinateSystem.WGS84 -> "地图选点 · GPS 坐标"
        else -> "高德坐标"
    }
    val location = runtime.locations.recent?.takeIf { hasLocation && it.isRecentDeviceFix(System.currentTimeMillis()) }
    val distance = if (place.hasCoordinates && location != null) {
        val (lat, lon) = place.mapCoordinates()
        "距当前位置 " + formatDistance(distanceMeters(location.lat, location.lon, lat, lon))
    } else null
    val status = when {
        location != null -> "当前位置已获取"
        place.hasCoordinates -> "已保存导航坐标"
        else -> "按名称导航"
    }
    body.put(label("●  $status", 14, Ink.success, true), gap = gap)
    val coordinates = if (place.hasCoordinates) place.coordinateText else null
    body.put(label(listOfNotNull(mode, coordinates, distance).joinToString(" · "), 16, Ink.muted).apply {
        leading(R.drawable.ic_target, Ink.muted)
    }, gap = 10)
    pane.flex(scroll(body))
    lateinit var go: Button
    go = button("高德导航", Ink.action, R.drawable.ic_nav) {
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

private fun MainActivity.voicePrint() = row().apply {
    val bars = intArrayOf(6, 10, 18, 12, 28, 42, 22, 16, 32, 54, 68, 44, 22, 36, 48, 28, 14, 34, 24, 12, 20, 10, 6)
    bars.forEachIndexed { i, h ->
        put(View(context).apply {
            background = shape(if (i < 11) Ink.from else Ink.to, 2)
            alpha = 1f - kotlin.math.abs(i - 11) / 15f
        }, 4, h, if (i == 0) 0 else 4)
    }
}

private fun MainActivity.detailTitle(name: String, symbol: Int, color: Int, sub: String, address: Boolean = false) =
    row().apply {
        val size = if (compact) 46 else 64
        put(iconTray(symbol, color, size), size, size)
        flex(column().apply {
            put(label(name, 22, bold = true))
            if (sub.isNotBlank()) put(label(sub, if (address) 16 else 14, Ink.muted), gap = if (address) 8 else 4)
        }, if (compact) 12 else 18)
    }

private fun MainActivity.tools(primary: View, edit: () -> Unit, delete: () -> Unit) = row().apply {
    flex(primary, weight = if (roomy) 3.8f else 2f)
    val gap = if (compact) 8 else 14
    flex(button("编辑", click = edit), gap)
    flex(button("删除", Ink.rose, tint = Ink.danger, click = delete), gap)
}

private fun MainActivity.confirmDelete(name: String, action: () -> Unit) =
    confirm("确认删除", "要删除「$name」吗？删除后无法恢复。", "删除", action)

private fun MainActivity.emptyLibrary(title: String, sub: String, add: View) = panel().apply {
    gravity = Gravity.CENTER
    put(label(title, bodySp + 4, bold = true), width = -2)
    put(note(sub), width = -2, gap = 10)
    put(add, width = -2, gap = inset)
}
