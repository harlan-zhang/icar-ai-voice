package com.icar03.localvoice

import android.app.Dialog
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import com.icar03.localvoice.map.PlacePicker
import com.icar03.localvoice.map.PlaceCandidate
import com.icar03.localvoice.map.PlaceLookup
import com.icar03.localvoice.map.candidateRow
import com.icar03.localvoice.model.CoordinateSystem
import com.icar03.localvoice.model.PoiPlace
import com.icar03.localvoice.model.ShortcutActionOption
import com.icar03.localvoice.model.VoiceShortcut
import com.icar03.localvoice.nlu.PoiMatcher
import com.icar03.localvoice.ui.*
import com.icar03.localvoice.xiaozhi.XiaozhiOtaClient
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 操作键留在滚动区外。校验失败时保留编辑内容和键盘焦点。 */
private fun MainActivity.sheet(
    title: String,
    body: View,
    action: String = "",
    extra: View? = null,
    accent: Int = Ink.mint,
    maxWidth: Int = 660,
    secondary: View? = null,
    onClose: () -> Unit = {},
    edited: () -> Boolean = { false },
    save: () -> Boolean = { true },
) {
    val dialog = object : Dialog(this) {
        override fun cancel() {
            if (!edited()) return super.cancel()
            confirm("放弃修改", "本次修改还没有保存。", "放弃修改") { dismiss() }
        }
    }
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    val box = panel().apply {
        // Keep background text from showing through a modal sheet.
        background = shape(Ink.panel, 22).apply { colors = intArrayOf(0xFF203449.toInt(), Ink.rail) }
    }
    val close = button(if (action.isEmpty()) "关闭" else "取消", Ink.key) { dialog.cancel() }
    box.put(titleRow(title, close))
    val area = FrameLayout(this)
    fun arrange() {
        area.removeAllViews()
        (body.parent as? ViewGroup)?.removeView(body)
        (secondary?.parent as? ViewGroup)?.removeView(secondary)
        val panes = when {
            secondary == null -> scroll(body)
            wide -> row().apply {
                gravity = Gravity.TOP
                flex(scroll(body), weight = 0.83f)
                flex(scroll(secondary), inset)
            }
            else -> scroll(column().apply {
                put(body)
                put(secondary, gap = 16)
            })
        }
        area.addView(panes)
    }
    arrange()
    box.put(area, gap = 12, weight = 1f)
    if (extra != null || action.isNotEmpty()) {
        val actions = row()
        if (extra != null) actions.flex(extra)
        if (action.isNotEmpty()) {
            actions.flex(button(action, accent) {
                if (save()) dialog.dismiss()
            }, gap = if (extra != null) 10 else 0)
        }
        box.put(actions, gap = 14)
    }
    dialog.setContentView(box)
    val window = requireNotNull(dialog.window)
    window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    val decor = this.window.decorView
    fun resize() = window.setLayout(dp(minOf(screenWidth - 28, maxWidth)), WRAP_CONTENT)
    val listener = View.OnLayoutChangeListener { _, _, _, r, _, _, _, oldR, _ ->
        if (r != oldR) {
            if (secondary != null) arrange()
            resize()
        }
    }
    decor.addOnLayoutChangeListener(listener)
    dialog.setOnDismissListener {
        decor.removeOnLayoutChangeListener(listener)
        onClose()
    }
    dialog.show()
    resize()
}

internal fun MainActivity.confirm(title: String, message: String, positive: String, commit: () -> Unit) {
    sheet(title, label(message), positive, accent = Ink.amber) { commit(); true }
}

internal fun MainActivity.disclaimer() {
    sheet("免责声明与行车安全须知", label(FULL_DISCLAIMER_TEXT, noteSp).apply { setLineSpacing(0f, 1.3f) })
}

internal fun MainActivity.sponsor() {
    val size = minOf(screenHeight - 148, screenWidth - 80, 380).coerceAtLeast(160)
    val qr = ImageView(this).apply {
        contentDescription = "微信赞赏码"
        setImageResource(R.drawable.sponsor_qr)
        setBackgroundColor(Color.WHITE)
        scaleType = ImageView.ScaleType.FIT_CENTER
    }
    sheet("自愿支持作者", column().apply {
        gravity = Gravity.CENTER
        put(qr, size, size)
    }, maxWidth = size + 80)
}

internal fun MainActivity.logs() {
    val lines = runtime.getRecentLogs()
    val log = label(lines.ifBlank { "暂无日志" }, 14).apply {
        typeface = Typeface.MONOSPACE
        setTextIsSelectable(true)
    }
    val clear = button("清空", tint = Ink.rose) {
        runtime.clearLogs()
        log.text = "暂无日志"
    }
    sheet("调试日志", log, "复制全部", clear, maxWidth = 980) {
        copy("调试日志", log.text.toString())
        true
    }
}

internal fun MainActivity.editOta() {
    val url = field("https://", runtime.xiaozhiOta.getIdentity().otaUrl)
    val reset = button("填入官方地址") { url.setText(XiaozhiOtaClient.DEFAULT_OTA_URL) }
    sheet("小智 OTA 地址", url, "保存并重连", reset) {
        val value = url.text.toString().trim()
        if (value.toHttpUrlOrNull() == null) return@sheet url.reject("请输入完整的 HTTP 或 HTTPS 地址")
        runtime.xiaozhiOta.setOtaUrl(value)
        prefs.xiaozhiBound = false
        bindDevice()
        true
    }
}

internal fun MainActivity.editAmapKey(onSaved: () -> Unit) {
    val key = field("输入 Web 服务 Key", prefs.amapWebKey).apply {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        setSelectAllOnFocus(true)
    }
    val content = column().apply {
        put(note("在高德开放平台申请「Web服务」类型 Key，无需 SHA1 或包名。仅保存在本机，清空并保存后使用 Photon。"))
        put(key, gap = 12)
    }
    sheet("配置高德 Key", content, "保存", button("清空") { key.text.clear() }, edited = changed(key)) {
        if (!key.value().matches(Regex("[a-zA-Z0-9_-]{0,128}"))) return@sheet key.reject("请核对 Key，勿粘贴网址或空格")
        prefs.amapWebKey = key.value()
        deviceLocation.keyChanged()
        onSaved()
        true
    }
}

private fun EditText.reject(message: String): Boolean {
    requestFocus()
    error = message
    return false
}

private fun EditText.value() = text.toString().trim()
private fun changed(vararg fields: EditText): () -> Boolean {
    val initial = fields.map { it.value() }
    return { fields.indices.any { fields[it].value() != initial[it] } }
}

private fun EditText.terms() = value().split(',', '，', '、', '/').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

private fun EditText.onChange(update: () -> Unit) {
    addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) = update()
    })
}

internal fun IndexedValue<PoiPlace>.isCurrentIn(places: List<PoiPlace>) = places.getOrNull(index) === value

internal fun PoiPlace.withEditorLocation(raw: String, address: String) =
    withManualPoint(parseCoordinates(raw)).copy(address = address)

internal fun aliasSuggestions(name: String): List<String> {
    val key = PoiMatcher.normalizeName(name)
    when (key) {
        "家" -> return listOf("回家", "家里")
        "公司" -> return listOf("单位", "办公室")
    }
    val suffix = listOf("城市广场", "购物广场", "火车站", "地铁站", "广场", "商场", "大厦", "医院", "公园", "站")
        .firstOrNull { key.endsWith(it) } ?: return emptyList()
    val short = key.removeSuffix(suffix)
    if (short.length < 2) return emptyList()
    return when (suffix) {
        "城市广场", "购物广场" -> listOf(short + "广场", short)
        "火车站", "地铁站" -> listOf(short + "站")
        else -> listOf(short)
    }
}

private fun MainActivity.suggestionRow(name: EditText, aliases: EditText): View {
    val chips = row()
    val strip = sideScroll(chips)
    fun refresh() {
        val used = aliases.terms().map(PoiMatcher::normalizeName)
        chips.removeAllViews()
        for (alias in aliasSuggestions(name.value())) {
            if (PoiMatcher.normalizeName(alias) in used) continue
            chips.put(button("＋ $alias", Ink.active, tint = Ink.mint) {
                val values = PoiMatcher.cleanAliases(name.value(), aliases.terms() + alias)
                aliases.setText(values.joinToString("，"))
                aliases.setSelection(aliases.length())
            }, gap = if (chips.childCount == 0) 0 else 8)
        }
        strip.visibility = if (chips.childCount == 0) View.GONE else View.VISIBLE
    }
    name.onChange(::refresh)
    aliases.onChange(::refresh)
    refresh()
    return strip
}

private const val SUGGEST_DELAY_MS = 450L
private const val PREVIEW_COUNT = 5

internal fun canSuggestAddress(query: String) = query.length <= 120 && query.count { it.isLetterOrDigit() } >= 2

private class AddressSuggestions(
    private val host: MainActivity,
    private val address: EditText,
    private val select: (PoiPlace) -> Unit,
) {
    val list = host.column()
    private val handler = Handler(Looper.getMainLooper())
    private val lookup = PlaceLookup(host, ::display)
    private var filling = false
    private val submit = Runnable { lookup.search(address.value()) }

    init {
        address.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_DONE
        address.onChange {
            if (!filling) {
                cancel()
                val query = address.value()
                if (canSuggestAddress(query)) {
                    handler.postDelayed(submit, SUGGEST_DELAY_MS)
                }
            }
        }
    }

    fun cancel() {
        handler.removeCallbacks(submit)
        lookup.cancel()
        list.removeAllViews()
    }

    fun fill(value: String) {
        cancel()
        filling = true
        address.setText(value)
        filling = false
        host.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(address.windowToken, 0)
    }

    fun locationChanged() = lookup.locationChanged()

    private fun display(items: List<PlaceCandidate>, error: String?, loading: Boolean): Unit = with(host) {
        list.removeAllViews()
        val message = when {
            loading -> "正在联网搜索附近地址… · ${lookup.provider}"
            error != null -> error
            items.isEmpty() -> "未找到地址，可补充城市或继续手填"
            else -> listOf(lookup.provider, lookup.distanceOrigin, "点选回填").filter(String::isNotEmpty).joinToString(" · ")
        }
        list.put(note(message, if (error == null) Ink.mint else Ink.amber), gap = 6)
        fun append(rows: List<PlaceCandidate>) {
            for (item in rows) {
                list.put(candidateRow(item).tappable(Ink.rail) { select(item.place) }, gap = 5)
            }
        }
        append(items.take(PREVIEW_COUNT))
        if (items.size > PREVIEW_COUNT) {
            list.put(button("显示全部 ${items.size} 个结果") {
                list.removeViewAt(list.childCount - 1)
                append(items.drop(PREVIEW_COUNT))
            }, gap = 6)
        }
        list.post {
            if (address.hasFocus() && list.childCount > 0 && list.isAttachedToWindow) {
                address.requestRectangleOnScreen(Rect(0, 0, address.width, address.height + dp(108)))
            }
        }
    }
}

internal fun MainActivity.editPlace(existing: IndexedValue<PoiPlace>?) {
    val original = existing?.value ?: PoiPlace("")
    val name = field("如 远大城市广场", original.name)
    val aliases = field("多个别名用逗号分隔", original.aliases.joinToString("，"))
    val address = field("输入地址，自动联网联想", original.address)
    val coords = field("纬度, 经度", original.coordinateText)
    var locationDraft = original
    fun currentLocation() = locationDraft.withEditorLocation(coords.value(), address.value()).copy(name = name.value())

    val detail = note("")
    val clear = button("清空坐标") { coords.text.clear() }
    val swap = button("互换经纬度", Ink.active, tint = Ink.mint) {
        val corrected = detectSwappedCoordinates(coords.value()) ?: return@button
        coords.setText(locationDraft.withManualPoint(corrected).coordinateText)
    }
    fun refreshDetail() {
        val raw = coords.value()
        val reversed = detectSwappedCoordinates(raw) != null
        val point = currentLocation()
        clear.visibility = if (raw.isEmpty()) View.GONE else View.VISIBLE
        swap.visibility = if (reversed) View.VISIBLE else View.GONE
        detail.setTextColor(if (reversed) Ink.amber else Ink.muted)
        detail.text = when {
            reversed -> "看起来经度在前，请互换经纬度。"
            raw.isEmpty() -> "留空按名称搜索。手填高德坐标示例 31.2304, 121.4737"
            !point.hasCoordinates -> "请输入纬度和经度，用逗号、分号或空格分隔。"
            point.coordinateSystem == CoordinateSystem.WGS84 -> "地图选点 · GPS 坐标"
            locationDraft.coordinateSystem == CoordinateSystem.WGS84 -> "已改为手填高德坐标，请核对详细地址。"
            else -> "高德坐标 · 纬度在前，经度在后"
        }
    }
    refreshDetail()
    coords.onChange(::refreshDetail)
    lateinit var suggestions: AddressSuggestions
    fun accept(point: PoiPlace) {
        locationDraft = point
        if (name.value().isBlank() && point.name.isNotBlank()) name.setText(point.name)
        suggestions.fill(point.address)
        coords.error = null
        coords.setText(point.coordinateText)
        if (name.value().isEmpty()) name.requestFocus()
    }
    suggestions = AddressSuggestions(this, address, ::accept)
    fun pick(search: Boolean) {
        suggestions.cancel()
        PlacePicker(this, currentLocation(), search, ::accept).show()
    }
    val locationStatus = button("", Ink.rail, tint = Ink.mint) { deviceLocation.request() }
    val stopObserving = deviceLocation.observe {
        locationStatus.text = deviceLocation.status
        suggestions.locationChanged()
    }
    lateinit var keyButton: Button
    fun updateKeyButton() {
        keyButton.visibility = if (prefs.amapWebKey.isBlank()) View.VISIBLE else View.GONE
    }
    keyButton = button("配置高德 Key（国内地址更全）") {
        suggestions.cancel()
        editAmapKey(::updateKeyButton)
    }
    updateKeyButton()
    val form = column().apply {
        put(note("地点名称"))
        put(name, gap = 6)
        put(note("语音别名（选填）"), gap = 14)
        put(aliases, gap = 6)
        put(suggestionRow(name, aliases), gap = 6)
        put(note("详细地址（选填，输入 2 字后联网联想）"), gap = 14)
        put(address, gap = 6)
        put(suggestions.list)
    }
    val location = column().apply {
        put(note("导航位置（选填）"))
        put(locationStatus, gap = 6)
        put(keyButton, gap = 6)
        put(row().apply {
            flex(button("联网搜索", Ink.active, tint = Ink.mint) { pick(true) })
            flex(button("地图选点", symbol = R.drawable.ic_pin) { pick(false) }, gap = 8)
        }, gap = 6)
        put(coords, gap = 10)
        put(detail, gap = 8)
        put(row().apply {
            flex(clear)
            flex(swap, gap = 8)
        }, gap = 6)
        put(note("高德或 Photon 接收地址输入、搜索词及参考坐标。无定位时可由高德按 IP 识别城市。地图由 OpenStreetMap 加载。"), gap = 8)
    }
    val fieldsChanged = changed(name, aliases, coords, address)
    sheet(if (existing == null) "新增地点" else "编辑地点", form, "保存地点",
        maxWidth = 960, secondary = location, onClose = {
            suggestions.cancel()
            stopObserving()
        }, edited = {
            fieldsChanged() || original.coordinateSystem != locationDraft.coordinateSystem
        }) {
        if (PoiMatcher.normalizeName(name.value()).isEmpty()) return@sheet name.reject("请输入地点名称")
        val places = runtime.poiMatcher.getPlaces().toMutableList()
        if (existing != null && !existing.isCurrentIn(places)) return@sheet name.reject("地点已更改，请退出后重新打开")
        val duplicate = places.getOrNull(PoiMatcher.indexOfName(places, name.value(), existing?.index))
        if (duplicate != null) return@sheet name.reject("已有同名地点「${duplicate.name}」，请换个名称或直接编辑原地点")
        val entry = currentLocation().copy(aliases = PoiMatcher.cleanAliases(name.value(), aliases.terms()))
        if (coords.value().isNotEmpty() && !entry.hasCoordinates) return@sheet coords.reject(detail.text.toString())
        if (existing == null) places.add(entry) else places[existing.index] = entry
        selectedPlace = entry
        runtime.savePoisToDisk(places)
        true
    }
    promptLocationOnce()
}

private val coordinateSeparator = Regex("""\s*[,，;；]\s*|\s+""")

private fun coordinateValues(raw: String): Pair<Double, Double>? {
    val parts = raw.trim().split(coordinateSeparator, limit = 3)
    if (parts.size != 2) return null
    val first = parts[0].toDoubleOrNull() ?: return null
    val second = parts[1].toDoubleOrNull() ?: return null
    return first to second
}

internal fun parseCoordinates(raw: String): Pair<Double, Double>? =
    coordinateValues(raw)?.takeIf { (lat, lon) -> PoiPlace.validCoordinates(lat, lon) }

internal fun detectSwappedCoordinates(raw: String): Pair<Double, Double>? {
    val (lon, lat) = coordinateValues(raw) ?: return null
    if (lon in -90.0..90.0 || !PoiPlace.validCoordinates(lat, lon)) return null
    return lat to lon
}

internal fun MainActivity.editScene(existing: VoiceShortcut?) {
    val name = field("如 雨天出行", existing?.name.orEmpty())
    val triggers = field("如 下雨了，雨天模式", existing?.triggers?.joinToString("，").orEmpty())
    val current = existing?.actions.orEmpty()
    val caps = prefs.vehicleCapabilities
    val options = ShortcutActionOption.availableToAdd(current, caps)
    val choices = column()
    val counter = label("", bodySp, Ink.mint, true)
    val boxes = (current + options).mapIndexed { index, action ->
        val enabled = caps.isActionSupported(action).first
        val title = ShortcutActionOption.describeAction(action) + if (enabled) "" else "（本车未配备）"
        val box = check(title, index < current.size)
        choices.put(box)
        choices.rule()
        action to box
    }
    fun picked() = boxes.filter { it.second.isChecked }.map { it.first }
    val conflict = note("同一设备选了多个动作，将按列表顺序执行。", Ink.amber)
    fun recount() {
        val actions = picked()
        counter.text = getString(R.string.selected_count, actions.size)
        val targets = actions.map { listOf(it.type, it.params["seat"], it.params["area"], it.params["zone"]) }
        conflict.visibility = if (targets.distinct().size < targets.size) View.VISIBLE else View.GONE
    }
    boxes.forEach { (_, box) -> box.setOnCheckedChangeListener { _, _ -> recount() } }
    recount()
    val info = column().apply {
        put(note("组合名称"))
        put(name, gap = 6)
        put(note("语音触发词（选填）"), gap = 14)
        put(triggers, gap = 6)
        put(note("多个触发词用逗号分隔，也可以直接说组合名称。"), gap = 10)
        put(counter, gap = 18)
        put(conflict, gap = 8)
        put(note("仅列出本车支持的动作和已保存的动作，执行顺序由上到下。"), gap = 8)
    }
    val dirty = changed(name, triggers)
    sheet(if (existing == null) "新增组合" else "编辑组合", info, "保存组合",
        maxWidth = 950, secondary = choices, edited = { dirty() || current != picked() }) {
        if (name.value().isBlank()) return@sheet name.reject("请输入组合名称")
        val actions = picked()
        if (actions.isEmpty()) {
            toast("请至少选择一个动作")
            return@sheet false
        }
        val scene = (existing ?: VoiceShortcut(name = name.value())).copy(
            name = name.value(), triggers = triggers.terms(), actions = actions,
        )
        val scenes = runtime.shortcutManager.getAll().toMutableList()
        if (existing == null) scenes.add(scene) else {
            val index = scenes.indexOf(existing)
            if (index < 0) return@sheet name.reject("组合已更改，请退出后重新打开")
            scenes[index] = scene
        }
        selectedScene = scene.id
        runtime.saveShortcutsToDisk(scenes)
        true
    }
}
