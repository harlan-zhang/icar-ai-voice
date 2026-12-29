package com.icar03.localvoice.map

import com.icar03.localvoice.model.CoordinateSystem
import com.icar03.localvoice.model.PoiPlace
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

internal class SearchServiceException(message: String) : Exception(message)

internal fun JSONObject.field(key: String) = (opt(key) as? String)?.trim().orEmpty()

internal data class DrivingRouteInfo(
    val distanceMeters: Int,
    val durationSeconds: Int,
    val trafficLights: Int,
    val tollsYuan: Int,
    val strategy: String,
    val smoothMeters: Int,
    val slowMeters: Int,
    val congestedMeters: Int,
    val severeMeters: Int,
) {
    fun summary(): String {
        fun length(meters: Int) = if (meters < 100) "$meters 米" else String.format(Locale.ROOT, "%.1f 公里", meters / 1000.0)
        val segments = listOf("畅通" to smoothMeters, "缓行" to slowMeters, "拥堵" to congestedMeters, "严重拥堵" to severeMeters)
            .filter { it.second > 0 }
        return buildList {
            add("全程 ${length(distanceMeters)}")
            add("预计约 ${(durationSeconds / 60.0).roundToInt().coerceAtLeast(1)} 分钟")
            if (trafficLights > 0) add("$trafficLights 个红绿灯")
            if (tollsYuan > 0) add("预计收费 $tollsYuan 元")
            if (segments.isEmpty()) add("暂无分段实时路况")
            else add(segments.joinToString("、", prefix = "已知路况为", transform = { (status, meters) -> "$status ${length(meters)}" }))
        }.joinToString("，")
    }
}

internal object AmapWebSearch {
    private fun endpoint(path: String, key: String) =
        "https://restapi.amap.com/v3/$path".toHttpUrl().newBuilder()
            .addQueryParameter("key", key)

    private fun coordinates(lat: Double, lon: Double): String {
        require(PoiPlace.validCoordinates(lat, lon))
        return String.format(Locale.ROOT, "%.6f,%.6f", lon, lat)
    }

    private fun HttpUrl.Builder.position(lat: Double, lon: Double): HttpUrl.Builder {
        require(PoiPlace.validCoordinates(lat, lon))
        val (gcjLat, gcjLon) = CoordinateConverter.wgs84ToGcj02(lat, lon)
        return addQueryParameter("location", coordinates(gcjLat, gcjLon))
    }

    private fun search(path: String, key: String, keyword: String) = endpoint("place/$path", key)
        .addQueryParameter("extensions", "base")
        .addQueryParameter("keywords", keyword)
        .addQueryParameter("offset", "15")

    fun textRequest(key: String, intent: SearchIntent, restrict: Boolean = intent.isExplicitRegion): Call {
        val url = search("text", key, intent.keyword)
        val region = intent.targetCity.ifBlank { intent.explicitProvince.orEmpty() }
        if (region.isNotBlank()) {
            url.addQueryParameter("city", region)
            url.addQueryParameter("citylimit", restrict.toString())
        }
        return PlaceSearch.newCall(url)
    }

    fun aroundRequest(key: String, keyword: String, center: UserLocation) =
        PlaceSearch.newCall(search("around", key, keyword)
            .position(center.lat, center.lon)
            .addQueryParameter("radius", "50000")
            .addQueryParameter("sortrule", "distance"))

    fun reverseRequest(key: String, lat: Double, lon: Double) =
        PlaceSearch.newCall(endpoint("geocode/regeo", key).addQueryParameter("extensions", "base").position(lat, lon))

    fun ipRequest(key: String) = PlaceSearch.newCall(endpoint("ip", key))

    fun drivingRequest(
        key: String, originGcjLat: Double, originGcjLon: Double, destGcjLat: Double, destGcjLon: Double,
    ) = PlaceSearch.newCall(endpoint("direction/driving", key)
        .addQueryParameter("origin", coordinates(originGcjLat, originGcjLon))
        .addQueryParameter("destination", coordinates(destGcjLat, destGcjLon))
        .addQueryParameter("extensions", "all")
        .addQueryParameter("strategy", "0"))

    private fun response(json: String): JSONObject {
        val data = JSONObject(json)
        if (data.optString("status") == "1") return data
        val code = data.optString("infocode")
        throw SearchServiceException(when (code) {
            "10001" -> "高德 Key 无效，请检查配置（10001）"
            "10009" -> "高德 Key 平台不符，请申请「Web服务」类型 Key（10009）"
            "10003" -> "高德今日配额已用完（10003）"
            "10004", "10014", "10019", "10020", "10021" -> "高德请求过于频繁，请稍后重试"
            else -> "高德服务请求失败" + if (code.matches(Regex("[0-9]{5}"))) "（$code）" else ""
        })
    }

    private fun parsePoint(raw: String): Pair<Double, Double>? {
        val coords = raw.split(',')
        if (coords.size != 2) return null
        val lon = coords[0].toDoubleOrNull() ?: return null
        val lat = coords[1].toDoubleOrNull() ?: return null
        return if (PoiPlace.validCoordinates(lat, lon)) lat to lon else null
    }

    fun parseIp(json: String): UserLocation? {
        val data = response(json)
        val province = data.field("province")
        val city = data.field("city")
        if (province.isBlank() && city.isBlank()) return null
        val center = regionCenter(province, city)
        val corners = data.field("rectangle").split(';')
        val a = corners.firstOrNull()?.let(::parsePoint)
        val b = corners.lastOrNull()?.let(::parsePoint)
        val (lat, lon) = if (corners.size == 2 && a != null && b != null && a != b) {
            CoordinateConverter.gcj02ToWgs84((a.first + b.first) / 2, (a.second + b.second) / 2)
        } else if (center != null) center.lat to center.lon else return null
        return UserLocation(lat, lon, province.ifBlank { center?.province.orEmpty() },
            city.ifBlank { center?.city.orEmpty() }, source = "ip", timestampMs = System.currentTimeMillis())
    }

    fun parseDriving(json: String): DrivingRouteInfo? {
        val path = response(json).optJSONObject("route")?.optJSONArray("paths")?.optJSONObject(0) ?: return null
        val distance = path.optInt("distance", -1)
        val duration = path.optInt("duration", -1)
        if (distance < 0 || duration < 0) return null
        val totals = mutableMapOf<String, Int>()
        val steps = path.optJSONArray("steps")
        for (i in 0 until (steps?.length() ?: 0)) {
            val segments = steps?.optJSONObject(i)?.optJSONArray("tmcs") ?: continue
            for (j in 0 until segments.length()) {
                val segment = segments.optJSONObject(j) ?: continue
                val status = segment.field("status")
                val meters = segment.optInt("distance", 0)
                if (meters > 0) totals[status] = (totals[status] ?: 0) + meters
            }
        }
        val tolls = path.optDouble("tolls", 0.0).takeIf { it.isFinite() && it >= 0 }?.roundToInt() ?: 0
        return DrivingRouteInfo(distance, duration, path.optInt("traffic_lights", 0).coerceAtLeast(0),
            tolls, path.field("strategy"), totals["畅通"] ?: 0, totals["缓行"] ?: 0,
            totals["拥堵"] ?: 0, totals["严重拥堵"] ?: 0)
    }

    private fun address(vararg parts: String): String = parts.filter { it.isNotBlank() }.distinct()
        .fold("") { prefix, part -> if (part.startsWith(prefix)) part else prefix + part }

    fun parsePlaces(json: String): List<PlaceCandidate> {
        val pois = response(json).getJSONArray("pois")
        return buildList {
            for (i in 0 until pois.length()) {
                val poi = pois.optJSONObject(i) ?: continue
                val name = poi.field("name")
                if (name.isEmpty()) continue
                val (lat, lon) = parsePoint(poi.field("location")) ?: continue
                val province = poi.field("pname")
                val city = poi.field("cityname")
                val district = poi.field("adname")
                val address = address(province, city, district, poi.field("address"))
                val place = PoiPlace(name, address = address, lat = lat, lon = lon, coordinateSystem = CoordinateSystem.GCJ02)
                add(PlaceCandidate(place, province, city, district, id = poi.field("id")))
            }
        }
    }

    fun parseReverse(json: String, lat: Double, lon: Double): PlaceCandidate? {
        val response = response(json)
        if (response.optJSONArray("regeocode")?.length() == 0) return null
        val geo = response.getJSONObject("regeocode")
        val component = geo.optJSONObject("addressComponent") ?: JSONObject()
        val province = component.field("province")
        val city = component.field("city").ifBlank { province.takeIf { it.endsWith("市") }.orEmpty() }
        val district = component.field("district").ifBlank { component.field("township") }
        val road = component.optJSONObject("streetNumber")
        val street = road?.let { it.field("street") + it.field("number") }.orEmpty()
        val building = component.optJSONObject("building")?.field("name").orEmpty()
            .ifBlank { component.optJSONObject("neighborhood")?.field("name").orEmpty() }
        val address = geo.field("formatted_address").ifBlank { address(province, city, district, street, building) }
        val name = building.ifBlank { street }.ifBlank { address }
        if (name.isEmpty()) return null
        val point = PoiPlace(name, address = address, lat = lat, lon = lon, coordinateSystem = CoordinateSystem.WGS84)
        return PlaceCandidate(point, province, city, district)
    }
}
