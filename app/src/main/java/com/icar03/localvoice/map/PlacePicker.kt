package com.icar03.localvoice.map

import android.app.Dialog
import android.content.Context
import android.content.res.Configuration
import android.text.InputType
import android.view.KeyEvent
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import com.icar03.localvoice.MainActivity
import com.icar03.localvoice.R
import com.icar03.localvoice.model.PoiPlace
import com.icar03.localvoice.ui.*

internal class PlacePicker(
    private val host: MainActivity,
    initialPlace: PoiPlace,
    focusSearch: Boolean,
    private val accept: (PoiPlace) -> Unit,
) : Dialog(host, if (Ink.day) android.R.style.Theme_Material_Light_NoActionBar else android.R.style.Theme_Material_NoActionBar) {
    private val lookup = PlaceLookup(host, ::showResults)
    private var reverse: PlaceRequest? = null
    private var selected = initialPlace.takeIf { it.hasCoordinates }
    private val keyboard = host.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    private val query = host.field("城市、地点或地址", if (focusSearch) initialPlace.name else "")
    private val status = host.note("")
    private val locationStatus = host.note("", Ink.action).limit(2).pad(12, 4)
        .tappable(Ink.secondary) { host.deviceLocation.request() }
    private val results = host.column()
    private val resultsScroll = host.scroll(results)
    private val menu = host.column().apply {
        background = host.shape(Ink.rail)
        put(status.pad(14, 8))
        put(locationStatus)
        flex(resultsScroll)
    }
    private val map = PointMap(host).apply {
        onPoint = { select(it, fromMap = true) }
    }
    private val body = host.row()
    private val selectionTitle = host.label("", bold = true).limit()
    private val coords = host.note("").limit()
    private val confirm = host.button("使用此位置", Ink.action) {
        selected?.let {
            accept(it)
            dismiss()
        }
    }

    init {
        with(host) {
            val root = object : LinearLayout(host) {
                override fun onConfigurationChanged(newConfig: Configuration) {
                    super.onConfigurationChanged(newConfig)
                    if (results.getChildAt(0)?.tag == HELP) showHelp()
                    arrange()
                    map.post { map.recenterMarker() }
                }
            }.apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Ink.canvas)
                pad(inset, 10)
                put(searchBar())
                flex(body, 10)
                put(row().apply {
                    flex(column().apply {
                        put(selectionTitle)
                        put(coords, gap = 4)
                    })
                    put(confirm, gap = 8)
                }, gap = 10)
            }
            body.addView(menu)
            body.addView(map)
            arrange()
            this@PlacePicker.setContentView(root)
        }
        window?.themeBars()
        window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
            if (focusSearch) WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
            else WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        if (focusSearch) {
            query.requestFocus()
            query.selectAll()
        }
        val stopObserving = host.deviceLocation.observe {
            locationStatus.text = host.deviceLocation.status
            map.showRegion(selected, host.deviceLocation.reference)
            lookup.locationChanged()
        }
        setOnDismissListener {
            stopObserving()
            lookup.cancel()
            reverse?.cancel()
            reverse = null
        }
        showHelp()
        updateSelection()
    }

    private fun arrange() = with(host) {
        body.orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        menu.layoutParams = if (wide) {
            LinearLayout.LayoutParams(dp((screenWidth / 3).coerceIn(232, 432)), MATCH_PARENT)
        } else {
            val menuHeight = when {
                results.getChildAt(results.childCount - 1)?.tag is PoiPlace -> 186
                results.getChildAt(0)?.tag == RETRY -> 120
                else -> 92
            }
            LinearLayout.LayoutParams(MATCH_PARENT, dp(menuHeight + keySize))
        }
        map.layoutParams = if (wide) {
            LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { marginStart = dp(12) }
        } else {
            LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = dp(10) }
        }
    }

    private fun searchBar() = with(host) {
        query.apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setOnEditorActionListener { _, action, event ->
                val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
                if (action == EditorInfo.IME_ACTION_SEARCH || enter) {
                    search()
                    true
                } else false
            }
        }
        row().apply {
            put(button("返回") { dismiss() })
            flex(query, 8)
            put(button("×") {
                lookup.cancel()
                query.text.clear()
                query.error = null
                query.requestFocus()
                showHelp()
                arrange()
            }.apply {
                contentDescription = "清空搜索"
                textSize = 24f
                pad(0)
            }, keySize, keySize, 4)
            put(button("搜索", Ink.selected, tint = Ink.action) { search() }, gap = 8)
        }
    }

    private fun showHelp() = with(host) {
        status.text = getString(R.string.place_search_provider, lookup.provider)
        status.setTextColor(Ink.action)
        results.removeAllViews()
        results.put(note("输入城市和地名，或轻点地图标记并查询地址。").pad(14, 2).apply { tag = HELP })
        if (wide) {
            results.put(note("双指缩放或点右侧加减键，拖动浏览地图。再次轻点可调整标记。").pad(14, 6), gap = 12)
            results.put(note("请停车后操作", Ink.sun).pad(14, 6), gap = 8)
        }
    }

    private fun search() {
        val text = query.text.toString().trim()
        if (text.isEmpty()) {
            query.requestFocus()
            query.error = "请输入地点或地址"
            return
        }
        if (text.length > 120) {
            query.error = "请缩短搜索内容"
            return
        }
        keyboard.hideSoftInputFromWindow(query.windowToken, 0)
        query.clearFocus()
        lookup.search(text, map.searchBias())
    }

    private fun showResults(places: List<PlaceCandidate>, error: String?, loading: Boolean): Unit = with(host) {
        val message = when {
            loading -> "正在搜索…"
            error != null -> error
            places.isEmpty() -> "未找到地点，请加上城市或换个关键词"
            else -> listOf("${places.size} 处", lookup.distanceOrigin).filter(String::isNotEmpty).joinToString(" · ")
        }
        status.text = listOf(lookup.provider, message).joinToString(" · ")
        status.setTextColor(if (error != null || places.isEmpty() && !loading) Ink.danger else Ink.action)
        results.removeAllViews()
        if (error != null) results.put(button("重试", Ink.selected, tint = Ink.action, click = ::search).apply { tag = RETRY })
        for (candidate in places) results.put(candidateRow(candidate), gap = 4)
        resultsScroll.scrollTo(0, 0)
        arrange()
        highlight()
    }

    private fun highlight() {
        for (i in 0 until results.childCount) {
            val item = results.getChildAt(i)
            val place = item.tag as? PoiPlace ?: continue
            item.isSelected = place == selected
            item.tappable(if (item.isSelected) Ink.selected else Ink.card, 10) { select(place, fromMap = false) }
        }
    }

    private fun select(point: PoiPlace, fromMap: Boolean) {
        keyboard.hideSoftInputFromWindow(query.windowToken, 0)
        reverse?.cancel()
        reverse = null
        selected = point
        map.mark(point, centerOnPoint = !fromMap)
        highlight()
        if (!fromMap) return updateSelection()

        reverse = PlaceSearch.reverse(host.prefs.amapWebKey, requireNotNull(point.lat), requireNotNull(point.lon)) { nearest, error ->
            if (!isShowing || host.isDestroyed) return@reverse
            reverse = null
            if (nearest != null) selected = point.withNearestAddress(nearest.place)
            updateSelection(error ?: if (nearest == null) "暂无地址，可直接使用坐标" else null)
        }
        updateSelection()
    }

    private fun updateSelection(message: String? = null) {
        val point = selected
        selectionTitle.text = when {
            point == null -> "尚未选择位置"
            point.name.isBlank() -> point.coordinateText
            else -> point.name
        }
        coords.text = when {
            point == null -> "点搜索结果或地图选点"
            reverse != null -> "正在获取地点信息…"
            message != null -> message
            point.name.isBlank() -> "地图标记"
            else -> point.address.ifBlank { point.coordinateText }
        }
        confirm.isEnabled = point != null
        confirm.alpha = if (point == null) 0.42f else 1f
    }
    private companion object {
        const val HELP = "map_help"
        const val RETRY = "map_retry"
    }
}
