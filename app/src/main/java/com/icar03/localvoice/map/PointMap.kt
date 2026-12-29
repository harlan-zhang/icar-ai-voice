package com.icar03.localvoice.map

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.Toast
import com.icar03.localvoice.R
import com.icar03.localvoice.model.CoordinateSystem
import com.icar03.localvoice.model.PoiPlace
import com.icar03.localvoice.ui.*
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import java.io.File
import kotlin.math.round

internal fun allTilesMissing(total: Int, notFound: Int) = total > 0 && notFound == total

private fun createMap(context: Context): MapView {
    val app = context.applicationContext
    Configuration.getInstance().apply {
        // MAPNIK uses the normalized app identifier populated by load().
        osmdroidBasePath = app.cacheDir
        osmdroidTileCache = File(app.cacheDir, "osm")
        load(app, app.getSharedPreferences("map_tiles", Context.MODE_PRIVATE))
        userAgentValue = MAP_AGENT
        tileFileSystemCacheMaxBytes = 96L * 1024 * 1024
        tileFileSystemCacheTrimBytes = 72L * 1024 * 1024
    }
    return MapView(context).apply {
        // PointMap owns pause/detach in that order, even when the child detaches first.
        setDestroyMode(false)
        setMultiTouchControls(true)
        isTilesScaledToDpi = true
        setVerticalMapRepetitionEnabled(false)
        minZoomLevel = 3.0
        zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
        overlayManager.tilesOverlay.loadingBackgroundColor = Ink.panel
        overlayManager.tilesOverlay.loadingLineColor = Ink.line
        contentDescription = "地图，拖动平移，双指缩放，轻点标记位置"
    }
}

internal class PointMap(context: Context) : FrameLayout(context), MapEventsReceiver {
    var onPoint: ((PoiPlace) -> Unit)? = null
    private val map = createMap(context)
    private val backToPin = context.icon(R.drawable.ic_pin).apply {
        contentDescription = "回到标记"
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        visibility = GONE
    }.tappable(Ink.rail) { recenterMarker() }.pad(12)
    private val marker = Marker(map).apply {
        icon = context.getDrawable(R.drawable.map_marker)
        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
        // Let taps just next to the tip pass through for fine adjustments.
        setOnMarkerClickListener { _, _ -> false }
        isEnabled = false
    }
    private val loading = context.note("").apply {
        background = context.shape(Ink.rail)
        gravity = Gravity.CENTER
        minimumHeight = context.dp(48)
        visibility = GONE
    }.pad(12, 8)
    private val retry = Runnable {
        loading.text = "地图未加载，点此重试"
        loading.setTextColor(Ink.amber)
        loading.setOnClickListener { waitForTiles(); map.invalidate() }
    }

    private fun waitForTiles() {
        loading.text = "正在加载地图…"
        loading.setTextColor(Ink.muted)
        loading.setOnClickListener(null)
        loading.isClickable = false
        postDelayed(retry, 8000)
    }

    private var interacted = false

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) interacted = true
        return super.dispatchTouchEvent(event)
    }

    fun showRegion(selected: PoiPlace?, nearby: UserLocation?) {
        if (interacted || marker.isEnabled) return
        if (selected != null) {
            mark(selected, centerOnPoint = true)
            return
        }
        if (nearby == null) {
            map.controller.setZoom(4.0)
            map.controller.setCenter(GeoPoint(35.0, 105.0))
        } else {
            map.controller.setZoom(11.0)
            map.controller.setCenter(GeoPoint(nearby.lat, nearby.lon))
        }
    }

    fun searchBias(): Pair<Double, Double>? {
        if (map.zoomLevelDouble < 9.0) return null
        val center = map.mapCenter
        return center.latitude to center.longitude
    }

    init {
        addView(map, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        map.overlays.add(MapEventsOverlay(this))
        map.overlays.add(marker)
        addView(loading, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
        val tiles = map.overlayManager.tilesOverlay.tileStates
        var empty = false
        tiles.runAfters.add(Runnable {
            val missing = allTilesMissing(tiles.total, tiles.notFound)
            if (empty != missing) {
                empty = missing
                post {
                    if (!isAttachedToWindow) return@post
                    removeCallbacks(retry)
                    loading.visibility = if (empty) VISIBLE else GONE
                    if (empty) waitForTiles()
                }
            }
        })
        addView(zoomButtons(), LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.END or Gravity.CENTER_VERTICAL))
        val credit = context.label("© OpenStreetMap contributors", 13)
            .tappable(Ink.rail, 0) { showCopyright() }.pad(8, 4)
        credit.minimumHeight = 0
        addView(credit, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.START))
    }

    private fun zoomButtons() = with(context) {
        fun zoom(label: String, description: String, change: () -> Unit) =
            button(label, Ink.rail, click = change).apply {
                textSize = 24f
                contentDescription = description
                pad(0)
            }
        column().apply {
            pad(10)
            put(zoom("＋", "放大地图") { map.controller.zoomIn() }, keySize, keySize)
            put(zoom("−", "缩小地图") { map.controller.zoomOut() }, keySize, keySize, 6)
            put(backToPin, keySize, keySize, 6)
        }
    }

    private fun showCopyright() {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.openstreetmap.org/copyright")))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, "请在浏览器查看 openstreetmap.org/copyright", Toast.LENGTH_LONG).show()
        }
    }

    fun mark(place: PoiPlace, centerOnPoint: Boolean) {
        val (lat, lon) = place.mapCoordinates()
        val point = GeoPoint(lat, lon)
        marker.position = point
        marker.isEnabled = true
        backToPin.visibility = VISIBLE
        if (centerOnPoint) {
            map.controller.setZoom(16.0)
            map.controller.setCenter(point)
        }
        map.invalidate()
    }

    override fun singleTapConfirmedHelper(p: GeoPoint): Boolean {
        val tiles = map.overlayManager.tilesOverlay.tileStates
        if (allTilesMissing(tiles.total, tiles.notFound)) {
            Toast.makeText(context, "地图加载中，请稍候或点重试", Toast.LENGTH_SHORT).show()
            return true
        }
        fun rounded(value: Double) = round(value * 1_000_000) / 1_000_000
        val lat = rounded(p.latitude)
        val lon = rounded(p.longitude)
        if (!PoiPlace.validCoordinates(lat, lon)) {
            Toast.makeText(context, "此位置超出地图范围，请重新选点", Toast.LENGTH_SHORT).show()
            return true
        }
        onPoint?.invoke(PoiPlace("", lat = lat, lon = lon, coordinateSystem = CoordinateSystem.WGS84))
        return true
    }

    override fun longPressHelper(p: GeoPoint) = false

    fun recenterMarker() {
        if (marker.isEnabled) map.controller.setCenter(marker.position)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        map.onResume()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(retry)
        map.onPause()
        map.onDetach()
        super.onDetachedFromWindow()
    }
}
