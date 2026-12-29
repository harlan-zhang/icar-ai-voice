package com.icar03.localvoice.map

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.icar03.localvoice.MainActivity
import com.icar03.localvoice.model.PoiPlace

/** Reference and distance coordinates are always WGS-84. */
internal data class UserLocation(
    val lat: Double,
    val lon: Double,
    val province: String = "",
    val city: String = "",
    val district: String = "",
    val source: String = "",
    val timestampMs: Long = 0L,
)

private const val FRESH_MS = 5 * 60_000L
private const val MCP_MAX_AGE_MS = 30 * 60_000L
private const val IP_TTL_MS = 15 * 60_000L
private const val MAX_CLOCK_SKEW_MS = 60_000L
private const val COMPARABLE_AGE_MS = 30_000L
private const val REGION_TTL_MS = 10 * 60_000L
private const val FIX_TIMEOUT_MS = 12_000L

internal fun isFreshFix(fixTimeMs: Long, nowMs: Long, maxAgeMs: Long = FRESH_MS): Boolean =
    nowMs - fixTimeMs in -MAX_CLOCK_SKEW_MS..maxAgeMs

internal val UserLocation.isIp get() = source == "ip"
internal fun UserLocation.validIp(now: Long) = isIp && now - timestampMs in 0 until IP_TTL_MS
internal fun UserLocation.isRecentDeviceFix(now: Long) =
    !isIp && source.isNotBlank() && source != "saved" && source != "map" && isFreshFix(timestampMs, now)

internal fun UserLocation.canReuseRegion(point: UserLocation, now: Long): Boolean =
    now - timestampMs in 0..REGION_TTL_MS && distanceMeters(lat, lon, point.lat, point.lon) < 2_000

private fun Location.point() = UserLocation(latitude, longitude, source = provider.orEmpty(), timestampMs = time)

private fun Location.usable(maxAgeMs: Long = FRESH_MS) = isFreshFix(time, System.currentTimeMillis(), maxAgeMs) &&
    PoiPlace.validCoordinates(latitude, longitude)

// A head unit may expose a provider that is unavailable to this particular permission grant.
private inline fun <T> fromProvider(provider: String, action: () -> T): T? = try {
    action()
} catch (_: SecurityException) {
    Log.w("DeviceLocation", "Permission denied for $provider")
    null
} catch (_: IllegalArgumentException) {
    Log.w("DeviceLocation", "Provider unavailable: $provider")
    null
}

/** Process-local cache shared by the UI and the MCP worker. Never starts background listeners. */
internal class RuntimeLocation(private val context: Context) {
    val manager = context.getSystemService(LocationManager::class.java)
    val fine get() = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val permitted get() = fine ||
        context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    @Volatile var recent: UserLocation? = null
    @Volatile var cachedRegion: UserLocation? = null
    @Volatile var cachedIp: UserLocation? = null
    val ipLocation get() = cachedIp?.takeIf { it.validIp(System.currentTimeMillis()) }

    fun providers(service: LocationManager) = buildList {
        if (Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
        add(LocationManager.NETWORK_PROVIDER)
        if (fine) add(LocationManager.GPS_PROVIDER)
        add(LocationManager.PASSIVE_PROVIDER)
    }.filter { provider ->
        fromProvider(provider) {
            val exists = if (Build.VERSION.SDK_INT >= 31) service.hasProvider(provider) else provider in service.allProviders
            exists && service.isProviderEnabled(provider)
        } == true
    }

    @SuppressLint("MissingPermission")
    fun lastKnown(service: LocationManager, providers: List<String>, maxAgeMs: Long = FRESH_MS): Location? {
        val fixes = providers.mapNotNull { provider ->
            fromProvider(provider) { service.getLastKnownLocation(provider) }?.takeIf { it.usable(maxAgeMs) }
        }
        val newest = fixes.maxOfOrNull { it.time } ?: return null
        return fixes.filter { newest - it.time <= COMPARABLE_AGE_MS }
            .minWith(compareBy<Location> { if (it.hasAccuracy()) it.accuracy else Float.MAX_VALUE }.thenByDescending { it.time })
    }

    private fun deviceFixForMcp(maxAgeMs: Long): UserLocation? {
        check(Looper.myLooper() != Looper.getMainLooper())
        if (!permitted) {
            recent = null
            return null
        }
        val now = System.currentTimeMillis()
        val cached = recent?.takeIf { isFreshFix(it.timestampMs, now, maxAgeMs) }
        if (maxAgeMs == MCP_MAX_AGE_MS && cached != null && cached.isRecentDeviceFix(now) && cached.city.isNotBlank()) {
            return cached
        }
        val last = manager?.let { lastKnown(it, providers(it), maxAgeMs) }?.point()
        return listOfNotNull(last, cached).maxByOrNull { it.timestampMs }
    }

    // A route needs the latest real coordinates, not an address lookup or an IP estimate.
    fun trafficOrigin(): UserLocation? = if (fine) deviceFixForMcp(FRESH_MS) else null

    fun resolveLocationForMcp(amapKey: String): UserLocation? {
        val point = deviceFixForMcp(MCP_MAX_AGE_MS)
        if (point == null) {
            if (amapKey.isBlank()) return null
            return ipLocation ?: AmapWebSearch.ipRequest(amapKey).fetchForMcp(AmapWebSearch::parseIp, 1500)
                .getOrNull()?.also { cachedIp = it }
        }
        if (point.city.isNotBlank()) return point
        val now = System.currentTimeMillis()
        val region = cachedRegion?.takeIf { it.canReuseRegion(point, now) }
            ?: reverseRegion(amapKey, point, now)
        if (!permitted) return null
        val result = if (region == null) point.approximateRegion() else
            point.copy(province = region.province, city = region.city, district = region.district)
        if (result.timestampMs >= (recent?.timestampMs ?: 0)) recent = result
        return result
    }

    private fun reverseRegion(key: String, point: UserLocation, now: Long): UserLocation? {
        if (key.isBlank()) return null
        val address = AmapWebSearch.reverseRequest(key, point.lat, point.lon)
            .fetchForMcp({ AmapWebSearch.parseReverse(it, point.lat, point.lon) }, 1500)
            .getOrNull() ?: return null
        if (address.city.isBlank() && address.province.isBlank()) return null
        return point.copy(province = address.province, city = address.city, district = address.district, timestampMs = now)
            .also { cachedRegion = it }
    }
}

/** Shared by the editor and its picker. Only active while a foreground dialog is observing. */
internal class DeviceLocation(private val host: MainActivity) {
    private val locations = host.runtime.locations
    private val manager = locations.manager
    private val main = Handler(Looper.getMainLooper())
    private val observers = mutableSetOf<() -> Unit>()
    private var reverse: PlaceRequest? = null
    private var ipRequest: PlaceRequest? = null
    val resolvingIp get() = ipRequest != null
    private var waiting = false
    private var failure: String? = null
    var current: UserLocation? = null
        private set
    private var saved: UserLocation? = null
    private val ipLocation get() = if (host.prefs.amapWebKey.isBlank()) null else locations.ipLocation
    val reference get() = current ?: ipLocation ?: saved

    val status: String get() {
        val point = current
        val city = ipLocation?.let { it.city.ifBlank { it.province } }
        val fallback = if (saved == null) "可直接搜索" else "参考已存地点"
        return when {
            point == null && city != null -> "网络城市 · $city · " + when {
                !host.hasLocation -> "点此开启精确定位"
                waiting -> "正在定位"
                else -> "点此重试定位"
            }
            resolvingIp -> "正在识别网络城市…"
            !host.hasLocation -> "未开启定位 · 点此开启附近优先 · $fallback"
            waiting -> "正在定位 · $fallback"
            point == null -> "定位不可用 · 点此重试 · $fallback"
            failure != null -> "已定位 · $failure"
            reverse != null -> "已定位 · 正在获取城市…"
            else -> "当前位置 · " + listOf(point.city.ifBlank { point.province }, point.district)
                .filter(String::isNotBlank).distinct().joinToString(" · ").ifBlank { "附近优先" }
        }
    }

    fun observe(update: () -> Unit): () -> Unit {
        observers += update
        if (observers.size == 1) refresh() else update()
        return {
            observers -= update
            if (observers.isEmpty()) {
                pause()
                host.cancelLocationResult()
                current = null
                saved = null
            }
        }
    }

    private fun notifyObservers() = observers.toList().forEach { it() }

    fun request() = host.askLocation { granted ->
        refresh()
        if (!granted) host.toast("未授权定位，仍可输入城市和地址搜索")
    }

    fun keyChanged() {
        locations.cachedRegion = null
        locations.cachedIp = null
        locations.recent = null
        refresh()
    }

    fun pause() {
        stopFix()
        ipRequest?.cancel()
        ipRequest = null
        reverse?.cancel()
        reverse = null
    }

    private val timeout = Runnable {
        stopFix()
        resolveIp()
        notifyObservers()
    }

    private fun resolveIp() {
        val key = host.prefs.amapWebKey
        if (key.isBlank() || ipLocation != null || resolvingIp) return
        ipRequest = PlaceRequest().apply {
            val call = AmapWebSearch.ipRequest(key)
            call.timeout().timeout(2500, java.util.concurrent.TimeUnit.MILLISECONDS)
            enqueue(call, AmapWebSearch::parseIp) { result ->
                ipRequest = null
                result.getOrNull()?.let { locations.cachedIp = it }
                notifyObservers()
            }
        }
    }

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            if (!waiting || !host.hasLocation || !location.usable()) return
            stopFix()
            useLocation(location)
        }
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit
        @Deprecated("Required on Android 8 and 9")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    private fun stopFix() {
        main.removeCallbacks(timeout)
        if (!waiting) return
        waiting = false
        manager?.removeUpdates(listener)
    }

    @SuppressLint("MissingPermission")
    fun refresh() {
        if (observers.isEmpty()) return
        pause()
        current = null
        failure = null
        saved = host.runtime.poiMatcher.getPlaces().firstOrNull { it.hasCoordinates }?.let {
            val (lat, lon) = it.mapCoordinates()
            UserLocation(lat, lon, source = "saved").approximateRegion()
        }
        val service = manager
        if (!host.hasLocation || service == null) {
            locations.recent = null
            resolveIp()
            return notifyObservers()
        }
        val providers = locations.providers(service)
        locations.lastKnown(service, providers)?.let { return useLocation(it) }
        // A provider can accept registration but never deliver a fix on a head unit.
        for (provider in providers) {
            val started = fromProvider(provider) {
                service.requestLocationUpdates(provider, 1000L, 0f, listener, Looper.getMainLooper())
            }
            if (started != null) waiting = true
        }
        if (waiting) main.postDelayed(timeout, FIX_TIMEOUT_MS)
        resolveIp()
        notifyObservers()
    }

    private fun useLocation(fix: Location) {
        ipRequest?.cancel()
        ipRequest = null
        val point = fix.point()
        val previous = locations.cachedRegion
        if (previous != null && previous.canReuseRegion(point, System.currentTimeMillis())) {
            current = point.copy(province = previous.province, city = previous.city, district = previous.district)
            locations.recent = current
            return notifyObservers()
        }
        current = point.approximateRegion()
        locations.recent = point
        reverse = PlaceSearch.reverse(host.prefs.amapWebKey, point.lat, point.lon) { address, error ->
            reverse = null
            if (!host.hasLocation) {
                current = null
            } else if (address != null && (address.city.isNotBlank() || address.province.isNotBlank())) {
                val result = point.copy(province = address.province, city = address.city, district = address.district)
                current = result
                locations.cachedRegion = result.copy(timestampMs = System.currentTimeMillis())
            } else failure = error ?: "未获取省市，按距离搜索"
            locations.recent = current
            notifyObservers()
        }
        notifyObservers()
    }
}
