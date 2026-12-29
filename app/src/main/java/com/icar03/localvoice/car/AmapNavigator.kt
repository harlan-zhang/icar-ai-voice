package com.icar03.localvoice.car

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import com.icar03.localvoice.map.CoordinateConverter
import com.icar03.localvoice.map.PlaceContextProvider
import com.icar03.localvoice.model.CoordinateSystem
import com.icar03.localvoice.model.PoiPlace
import com.icar03.localvoice.nlu.PoiMatcher

internal data class BroadcastCoordinates(val lat: Double, val lon: Double) {
    val dev = CoordinateSystem.GCJ02.amapDev
}

internal fun resolveBroadcastCoordinates(place: PoiPlace): BroadcastCoordinates? {
    if (place.lat == null && place.lon == null) return null
    require(place.hasCoordinates) { "目的地坐标无效" }
    val lat = requireNotNull(place.lat)
    val lon = requireNotNull(place.lon)
    if (place.coordinateSystem == CoordinateSystem.GCJ02) return BroadcastCoordinates(lat, lon)
    // Some MB_Auto versions ignore DEV=1. Send ready-to-use GCJ-02 coordinates.
    val (convertedLat, convertedLon) = CoordinateConverter.wgs84ToGcj02(lat, lon)
    return BroadcastCoordinates(convertedLat, convertedLon)
}

interface NavigationLauncher {
    fun launchNavigation(place: PoiPlace): Result<String>
}

// Older installations persisted the example instructions in the address field.
private val placeholderAddresses = PoiMatcher.defaultPlaces().map { it.address }.toSet()
private val PoiPlace.navigationAddress get() = address.trim().takeUnless { it in placeholderAddresses }.orEmpty()

internal val PoiPlace.homeOrWork: Int?
    get() {
        if (hasCoordinates || navigationAddress.isNotBlank()) return null
        return when (PoiMatcher.normalizeName(name)) {
            "家", "回家" -> 0
            "公司", "去公司" -> 1
            else -> null
        }
    }

/** Resolve on the calling worker only. Keep the original record intact on disk. */
internal fun PoiPlace.resolveForNavigation(provider: PlaceContextProvider?): PoiPlace {
    if (lat != null || lon != null || homeOrWork != null) return this
    val query = navigationAddress.ifBlank { name.trim() }
    val match = provider?.takeIf { it.hasAmapKey }?.searchPlaces(query, limit = 1)?.getOrNull()
        ?.firstOrNull { it.place.hasCoordinates && it.place.coordinateSystem == CoordinateSystem.GCJ02 }?.place
    return match ?: if (query == name) this else PoiPlace(query)
}

/** Build exactly the typed extras used by the OEM receiver, independently of Android's Intent. */
internal fun navigationExtras(place: PoiPlace): Map<String, Any> {
    val point = resolveBroadcastCoordinates(place)
    if (point != null) return mapOf(
        AmapNavigator.KEY_TYPE to AmapNavigator.TYPE_DIRECT_NAVI, "POINAME" to place.name,
        "LAT" to point.lat, "LON" to point.lon, "DEV" to point.dev, "STYLE" to 0,
    )
    place.homeOrWork?.let { dest ->
        return mapOf(AmapNavigator.KEY_TYPE to AmapNavigator.TYPE_HOME_CROP_NAVI, "DEST" to dest, "IS_START_NAVI" to 1)
    }
    val keyword = place.navigationAddress.ifBlank { place.name }
    return mapOf(
        AmapNavigator.KEY_TYPE to AmapNavigator.TYPE_KEYWORD_SEARCH,
        "KEYWORDS" to keyword, "EXTRA_KEYWORD" to keyword, "POINAME" to keyword,
        "DEV" to 0, "EXTRA_DEV" to 0, "EXTRA_IS_SHOW_LIST" to 1, "IS_START_NAVI" to 1,
    )
}

/**
 * Triggers iCAR 03 OEM native Amap (/system/priv-app/MB_Auto/MB_Auto.apk -> com.autonavi.amapauto)
 * directly via explicit package & component so Android 9 delivers to its static manifest receiver
 * and third-party Amap APKs cannot hijack the navigation intent.
 *
 * Verified from real car MB_AIService.odex & MB_Auto logcat:
 * - Receiver: com.autonavi.amapauto/com.mapbox.engine.service.broadcast.AmapAutoBroadcastReceiver
 * - Coordinate direct navigation: KEY_TYPE = 10038, POINAME (String), LAT (Double), LON (Double), DEV = 0
 * - Keyword search navigation:    KEY_TYPE = 10036, KEYWORDS (String), SOURCE_APP (String)
 * - MB_Auto StandardProtocol home/work: KEY_TYPE = 10040, DEST = 0/1, IS_START_NAVI = 1
 */
class AmapNavigator(private val context: Context) : NavigationLauncher {

    companion object {
        private const val TAG = "AmapNavigator"
        const val ACTION_AMAP_RECV = "AUTONAVI_STANDARD_BROADCAST_RECV"
        const val OEM_AMAP_PACKAGE = "com.autonavi.amapauto"
        const val OEM_AMAP_RECEIVER = "com.mapbox.engine.service.broadcast.AmapAutoBroadcastReceiver"

        const val KEY_TYPE = "KEY_TYPE"
        const val TYPE_KEYWORD_SEARCH = 10036
        const val TYPE_DIRECT_NAVI = 10038
        const val TYPE_HOME_CROP_NAVI = 10040
        private const val SOURCE_APP = "iCARLocalVoice"
    }

    override fun launchNavigation(place: PoiPlace): Result<String> {
        val destination = place.name
        return runCatching {
            val extras = navigationExtras(place)
            val intent = Intent(ACTION_AMAP_RECV).apply {
                addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                putExtra("SOURCE_APP", SOURCE_APP)

                for ((key, value) in extras) when (value) {
                    is Int -> putExtra(key, value)
                    is Double -> putExtra(key, value)
                    is String -> putExtra(key, value)
                    else -> error("不支持的导航参数 $key")
                }
            }

            val oemComponent = ComponentName(OEM_AMAP_PACKAGE, OEM_AMAP_RECEIVER)
            val oemProbe = Intent(ACTION_AMAP_RECV).setComponent(oemComponent)
            val hasOemReceiver = runCatching {
                context.packageManager.queryBroadcastReceivers(oemProbe, 0).isNotEmpty()
            }.getOrDefault(false)

            val targetLabel: String
            if (hasOemReceiver) {
                intent.setPackage(OEM_AMAP_PACKAGE)
                intent.component = oemComponent
                targetLabel = "车机原生高德(MB_Auto)"
            } else {
                val pkgProbe = Intent(ACTION_AMAP_RECV).setPackage(OEM_AMAP_PACKAGE)
                val hasAmapPkg = runCatching {
                    context.packageManager.queryBroadcastReceivers(pkgProbe, 0).isNotEmpty()
                }.getOrDefault(false)
                if (hasAmapPkg) {
                    intent.setPackage(OEM_AMAP_PACKAGE)
                    targetLabel = "高德车机版($OEM_AMAP_PACKAGE)"
                } else {
                    targetLabel = "系统广播(未检测到原生MB_Auto)"
                }
            }

            context.sendBroadcast(intent)

            val type = extras[KEY_TYPE]
            val method = when (type) {
                TYPE_DIRECT_NAVI -> "坐标导航"
                TYPE_HOME_CROP_NAVI -> "家/公司直达"
                else -> "关键词搜索"
            }
            val detail = "已发送至$targetLabel $method($type)"
            Log.i(TAG, detail)
            "$detail：$destination"
        }
    }
}
