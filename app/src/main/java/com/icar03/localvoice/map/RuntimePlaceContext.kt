package com.icar03.localvoice.map

import com.icar03.localvoice.AppPrefs
import com.icar03.localvoice.car.resolveBroadcastCoordinates
import com.icar03.localvoice.model.PoiPlace
import java.util.concurrent.TimeUnit

internal interface PlaceContextProvider {
    val hasAmapKey: Boolean
    fun currentLocation(): UserLocation?
    fun searchPlaces(query: String, limit: Int = 5): Result<List<PlaceCandidate>>
    fun trafficOrigin(): UserLocation?
    fun checkTraffic(origin: UserLocation, destination: PoiPlace): Result<String>
}

internal const val KEY_REQUIRED = "请先在设置 → 连接与调试中配置高德 Web 服务 Key"
internal const val FIX_REQUIRED = "请先授权精确位置并在地点编辑页获取最新定位，再查询实时路况"

internal fun voiceSearchIntent(query: String, point: UserLocation?): SearchIntent {
    val trimmed = query.trim()
    val keyword = trimmed.replaceFirst(Regex("^(最近|附近)的?"), "").trim().ifEmpty { trimmed }
    return parseSearchIntent(keyword, point)
}

internal fun UserLocation.description(now: Long): String {
    val area = listOf(province, city, district).filter(String::isNotBlank).distinct().joinToString("")
    return when {
        isIp -> "当前城市：$area（IP定位）"
        area.isBlank() -> "已定位，暂无省市信息"
        !isRecentDeviceFix(now) -> "上次定位：$area"
        else -> "当前位置：$area"
    }
}

/** Used on the MCP and local voice workers. Never asks for permissions or starts a GPS listener. */
internal class RuntimePlaceContext(
    private val locations: RuntimeLocation,
    private val prefs: AppPrefs,
) : PlaceContextProvider {
    override val hasAmapKey get() = prefs.amapWebKey.isNotBlank()

    override fun currentLocation() = locations.resolveLocationForMcp(prefs.amapWebKey)

    override fun searchPlaces(query: String, limit: Int): Result<List<PlaceCandidate>> {
        // Include region/IP lookup in the network budget before falling back to native navigation.
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        val key = prefs.amapWebKey
        val point = locations.resolveLocationForMcp(key)
        val intent = voiceSearchIntent(query, point)
        val device = point?.takeUnless { it.isIp }
        return PlaceSearch.searchForMcp(key, intent, deadline).map { hits ->
            val origin = intent.distanceOrigin(device, System.currentTimeMillis())
            PlaceRanker.rankPlaces(hits, intent, device).take(limit.coerceIn(1, 8))
                .map { it.copy(distanceOrigin = origin) }
        }
    }

    override fun trafficOrigin() = locations.trafficOrigin()

    override fun checkTraffic(origin: UserLocation, destination: PoiPlace): Result<String> {
        val key = prefs.amapWebKey
        if (key.isBlank()) return Result.failure(SearchServiceException(KEY_REQUIRED))
        if (!locations.fine || !origin.isRecentDeviceFix(System.currentTimeMillis())) {
            return Result.failure(SearchServiceException(FIX_REQUIRED))
        }
        val dest = resolveBroadcastCoordinates(destination)
            ?: return Result.failure(SearchServiceException("未找到目的地坐标"))
        val (lat, lon) = CoordinateConverter.wgs84ToGcj02(origin.lat, origin.lon)
        return AmapWebSearch.drivingRequest(key, lat, lon, dest.lat, dest.lon)
            .fetchForMcp(AmapWebSearch::parseDriving, timeoutMs = 4000L, maxBytes = 4 * 1024 * 1024L)
            .mapCatching { it?.summary() ?: throw SearchServiceException("高德未返回可用驾车路线") }
    }
}
