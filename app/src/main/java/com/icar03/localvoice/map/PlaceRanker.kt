package com.icar03.localvoice.map

import com.icar03.localvoice.model.PoiPlace
import com.icar03.localvoice.nlu.PoiMatcher
import java.util.Locale
import kotlin.math.*

internal data class PlaceCandidate(
    val place: PoiPlace,
    val province: String = "",
    val city: String = "",
    val district: String = "",
    val distanceMeters: Double? = null,
    val id: String = "",
    val distanceOrigin: String = "",
)

internal data class SearchIntent(
    val keyword: String,
    val explicitProvince: String?,
    val explicitCity: String?,
    val searchCenter: UserLocation?,
) {
    val isExplicitRegion get() = explicitProvince != null
    val targetCity get() = if (isExplicitRegion) explicitCity.orEmpty() else searchCenter?.city.orEmpty()
    val targetProvince get() = explicitProvince ?: searchCenter?.province.orEmpty()

    fun distanceOrigin(device: UserLocation?, now: Long): String = when {
        device != null -> if (device.isRecentDeviceFix(now)) "距当前位置" else "距上次定位"
        isExplicitRegion -> "距目标区域中心"
        searchCenter?.isIp == true -> "距城市中心"
        searchCenter?.source == "saved" -> "距已存地点"
        searchCenter?.source == "map" -> "距地图中心"
        else -> ""
    }
}

private data class Region(val name: String, val short: String, val center: UserLocation) {
    fun prefix(query: String) = when {
        query.startsWith(name) -> name
        query.startsWith(short) -> short
        else -> ""
    }
}

private object Regions {
    // Province rows precede their cities. Municipalities and SARs serve both roles.
    private val entries = buildList {
        val stream = checkNotNull(Regions::class.java.getResourceAsStream("/china-cities.tsv"))
        var province = ""
        stream.bufferedReader().forEachLine { line ->
            val (kind, name, short, lat, lon) = line.split('\t')
            if (kind == "P") province = name
            val city = if (kind == "C" || name.endsWith("市") || name.endsWith("特别行政区")) name else ""
            add(Region(name, short, UserLocation(lat.toDouble(), lon.toDouble(), province, city)))
        }
    }
    private val provinces = entries.filter { it.name == it.center.province }
    private val cities = entries.filter { it.center.city.isNotEmpty() }
    private val cityNames = cities.associateBy { it.name }
    private val shortNames = cities.associateBy { it.short }

    fun provinceName(name: String) = provinces.firstOrNull { it.name == name || it.short == name }?.name ?: name
    fun city(name: String) = cityNames[name] ?: shortNames[name]

    fun center(province: String, city: String): UserLocation? {
        val name = provinceName(province)
        val match = this.city(city)?.center
        if (match != null && (name.isEmpty() || match.province == name)) return match
        if (city.isNotEmpty()) return null
        return provinces.firstOrNull { it.name == name }?.center
    }

    fun nearest(location: UserLocation): UserLocation {
        val nearby = cities.minByOrNull {
            distanceMeters(location.lat, location.lon, it.center.lat, it.center.lon)
        }?.center ?: return location
        if (distanceMeters(location.lat, location.lon, nearby.lat, nearby.lon) > 35_000) return location
        return location.copy(province = nearby.province, city = nearby.city)
    }

    fun parse(query: String, current: UserLocation?): SearchIntent {
        val first = entries.maxByOrNull { it.prefix(query).length }?.takeIf { it.prefix(query).isNotEmpty() }
            ?: return SearchIntent(query, null, null, current)
        var remaining = query.removePrefix(first.prefix(query)).trimStart()
        var target = first.center
        if (target.city.isEmpty() && remaining.isNotEmpty()) {
            val city = cities.filter { it.center.province == target.province }
                .maxByOrNull { it.prefix(remaining).length }
            if (city != null && city.prefix(remaining).isNotEmpty()) {
                remaining = remaining.removePrefix(city.prefix(remaining)).trimStart()
                target = city.center
            }
        }
        return SearchIntent(remaining.ifEmpty { query }, target.province, target.city.ifEmpty { null }, target)
    }
}

internal fun parseSearchIntent(rawQuery: String, userLocation: UserLocation? = null) =
    Regions.parse(rawQuery.trim(), userLocation)

internal fun UserLocation.approximateRegion() = Regions.nearest(this)

internal fun regionCenter(province: String, city: String) = Regions.center(province, city)

internal fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
    return 2 * 6_371_000 * asin(sqrt(a.coerceIn(0.0, 1.0)))
}

internal fun formatDistance(meters: Double) = if (meters < 1000) "${meters.roundToInt()} m"
    else String.format(Locale.ROOT, "%.1f km", meters / 1000)

internal object PlaceRanker {
    private val building = Regex("""^(?:第)?[0-9a-z一二三四五六七八九十]+号?[栋幢座楼]$""")
    private val auxiliary = Regex(
        """停车场|停车库|车库|出入口|入口|出口|卫生间|洗手间|厕所|atm|公交站|公交车站|写字楼|[0-9a-z]+号?[栋幢楼座]|""" +
            """影城|电影院|影院|售楼处|营销中心|营业厅|充电站|充电桩|驿站|快递|便利店"""
    )
    private val tenantSuffixes = listOf("店", "大堂", "前台", "服务中心")
    private val branch = Regex("""[（(][^()（）]*店[)）]""")

    private fun relevance(place: PoiPlace, keyword: String): Int {
        val name = PoiMatcher.normalizeName(place.name)
        if (keyword.isEmpty()) return 0
        if (name == keyword || (name.endsWith(keyword) && Regions.city(name.removeSuffix(keyword)) != null)) return -1
        if (building.matches(name) && !name.contains(keyword)) return 5
        val merchant = (tenantSuffixes.any(name::endsWith) || branch.containsMatchIn(place.name)) &&
            tenantSuffixes.none(keyword::contains)
        val accessory = (merchant || auxiliary.containsMatchIn(name)) && !auxiliary.containsMatchIn(keyword)
        if (name.contains(keyword)) return if (accessory) 1 else 0
        if (keyword.length >= 2 && keyword.windowed(2).any { it in name }) return if (accessory) 3 else 2
        if (keyword in PoiMatcher.normalizeName(place.address)) return 3
        return 4
    }

    private data class Ranked(val candidate: PlaceCandidate, val text: Int, val region: Int)

    fun rankPlaces(candidates: List<PlaceCandidate>, intent: SearchIntent, userLocation: UserLocation?): List<PlaceCandidate> {
        val keyword = PoiMatcher.normalizeName(intent.keyword)
        val reference = userLocation ?: intent.searchCenter
        val targetCity = Regions.city(intent.targetCity)?.name ?: intent.targetCity
        val targetProvince = Regions.provinceName(intent.targetProvince).ifEmpty {
            Regions.city(targetCity)?.center?.province.orEmpty()
        }
        val unique = candidates.filter { it.place.hasCoordinates }
            .distinctBy { it.id.ifBlank { "${it.place.name}|${it.place.coordinateText}" } }
        val ranked = unique.map { candidate ->
            val cityInfo = Regions.city(candidate.city)
            val province = Regions.provinceName(candidate.province).ifEmpty { cityInfo?.center?.province.orEmpty() }
            val city = (cityInfo?.name ?: candidate.city).ifEmpty { Regions.city(province)?.name.orEmpty() }
            val region = when {
                targetCity.isNotEmpty() && targetCity == city -> 0
                targetProvince.isNotEmpty() && targetProvince == province -> 1
                else -> 2
            }
            val distance = reference?.let {
                val (lat, lon) = candidate.place.mapCoordinates()
                distanceMeters(it.lat, it.lon, lat, lon)
            }
            val result = candidate.copy(province = province, city = city, distanceMeters = distance)
            Ranked(result, relevance(candidate.place, keyword), region)
        }
        val hasMatch = ranked.any { it.text <= 2 }
        // Short brand searches (e.g. 万达) and explicit city requests must still prefer that region.
        val regionFirst = keyword.length <= 2 || intent.isExplicitRegion
        return ranked.filterNot { hasMatch && it.text == 5 }
            .sortedWith(compareBy(
                { if (regionFirst) it.text.coerceAtLeast(0) else it.text },
                { it.region }, { it.text }, { it.candidate.distanceMeters },
            ))
            .map { it.candidate }
    }
}
