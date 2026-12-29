package com.icar03.localvoice

import com.icar03.localvoice.map.*
import com.icar03.localvoice.model.CoordinateSystem
import com.icar03.localvoice.model.PoiPlace
import org.junit.Assert.*
import org.junit.Test

class PlaceRankerTest {
    private val here = UserLocation(23.04, 113.75, "广东省", "东莞市", "莞城街道")
    private fun candidate(name: String, city: String, lat: Double, lon: Double, province: String = "广东省") =
        PlaceCandidate(PoiPlace(name, lat = lat, lon = lon, coordinateSystem = CoordinateSystem.WGS84), province, city)

    private val dongcheng = candidate("东城万达广场", "东莞市", 23.03, 113.79)
    private val houjie = candidate("厚街万达广场", "东莞", 22.94, 113.67)
    private val guangzhou = candidate("广州万达广场", "广州市", 23.16, 113.27, "广东")
    private val beijing = candidate("北京万达广场", "北京市", 39.91, 116.45, "北京市")
    private val parking = candidate("东城万达广场停车场入口", "东莞市", 23.041, 113.75)

    @Test fun humenSearchRanksExactMallAboveCloserHotelLobbyAndRestaurant() {
        val humen = UserLocation(22.82, 113.67, "广东省", "东莞市", "虎门镇")
        fun nearby(name: String, km: Double) = candidate(name, "东莞市", humen.lat + km / 111.195, humen.lon)
        val lobby = nearby("乐嘉尊尚酒店东莞大朗远大城市广场店大堂", 30.8)
        val restaurant = nearby("杨国福麻辣烫(远大城市广场店)", 30.9)
        val mall = nearby("远大城市广场", 31.0)
        val result = PlaceRanker.rankPlaces(listOf(lobby, restaurant, mall), parseSearchIntent("远大城市广场", humen), humen)
        assertEquals(listOf(mall.place, lobby.place, restaurant.place), result.map { it.place })
        assertEquals(listOf("31.0 km", "30.8 km", "30.9 km"), result.map { formatDistance(it.distanceMeters!!) })
    }

    @Test fun exactNamesWithSpacingOrCityPrefixBeatOrdinaryContainment() {
        val near = candidate("大朗远大城市广场", "东莞市", 23.04, 113.751)
        for (name in listOf("远大 · 城市广场", "东莞远大城市广场", "东莞市远大城市广场")) {
            val exact = candidate(name, "东莞市", 23.04, 113.79)
            val ranked = PlaceRanker.rankPlaces(listOf(near, exact), parseSearchIntent("远大城市广场", here), here)
            assertEquals(name, ranked.first().place.name)
        }
    }

    @Test fun exactLandmarkWinsEvenWhenTheProviderOmitsCityMetadata() {
        val partial = candidate("大朗远大城市广场", "东莞市", 23.04, 113.751)
        val exact = candidate("远大城市广场", "", 23.04, 113.79, province = "")
        val ranked = PlaceRanker.rankPlaces(listOf(partial, exact), parseSearchIntent("远大城市广场", here), here)
        assertEquals(exact.place, ranked.first().place)
    }

    @Test fun tenantSuffixesAndBranchesAreSecondaryUnlessRequested() {
        val mall = candidate("大朗远大城市广场", "东莞市", 23.04, 113.79)
        val tenants = listOf("大堂", "前台", "酒店", "分店", "专卖店", "体验店", "旗舰店", "服务中心")
            .map { candidate("远大城市广场$it", "东莞市", 23.04, 113.751) } +
            candidate("餐厅（远大城市广场店）二层", "东莞市", 23.04, 113.752)
        fun first(query: String) = PlaceRanker.rankPlaces(tenants + mall, parseSearchIntent(query, here), here).first().place
        assertEquals(mall.place, first("远大城市广场"))
        assertEquals("远大城市广场服务中心", first("远大城市广场服务中心").name)
    }

    @Test fun cityProvinceAndMunicipalityPrefixesAreRecognized() {
        for (query in listOf("深圳市万达", "深圳 万达", "深圳万达", "广东省深圳市万达")) {
            val intent = parseSearchIntent(query, here)
            assertTrue(intent.isExplicitRegion)
            assertEquals("深圳市", intent.explicitCity)
            assertEquals("广东省", intent.explicitProvince)
            assertEquals("万达", intent.keyword)
            assertEquals(22.55, intent.searchCenter!!.lat, 0.03)
            assertEquals(114.05, intent.searchCenter.lon, 0.03)
        }
        val examples = mapOf("广州天河城" to ("广州市" to "天河城"), "北京南站" to ("北京市" to "南站"),
            "上海市人民广场" to ("上海市" to "人民广场"), "广东省珠海市万达" to ("珠海市" to "万达"),
            "新疆乌鲁木齐医院" to ("乌鲁木齐市" to "医院"), "昆山公园" to ("昆山市" to "公园"))
        examples.forEach { (query, expected) ->
            val parsed = parseSearchIntent(query, here)
            assertEquals(query, expected, parsed.explicitCity to parsed.keyword)
        }
        assertEquals("新疆维吾尔自治区", parseSearchIntent("新疆万达").explicitProvince)
    }

    @Test fun placeOnlyQueriesKeepTheirKeywordsAndPlainKeywordsInheritTheUserRegion() {
        for (query in listOf("深圳", "北京", "东莞市", "广东省", "广东省珠海市")) {
            assertEquals(query, parseSearchIntent(query, here).keyword)
        }
        val intent = parseSearchIntent(" 万达 ", here)
        assertNull(intent.explicitCity)
        assertNull(intent.explicitProvince)
        assertFalse(intent.isExplicitRegion)
        assertEquals("万达", intent.keyword)
        assertEquals(here, intent.searchCenter)
        assertEquals("东莞市", intent.targetCity)
        assertEquals("广东省", intent.targetProvince)
    }

    @Test fun localLandmarksRankByCityProvinceAndDistanceBeforeAccessories() {
        val noise = candidate("16栋", "东莞市", 23.0401, 113.75)
        val places = listOf(noise, parking, beijing, houjie, guangzhou, dongcheng, dongcheng)
        val result = PlaceRanker.rankPlaces(places, parseSearchIntent("万达", here), here)
        assertEquals(listOf(dongcheng, houjie, guangzhou, beijing, parking).map { it.place }, result.map { it.place })
        assertTrue(result[0].distanceMeters!! < result[1].distanceMeters!!)
        assertTrue(result.last().distanceMeters!! < result.first().distanceMeters!!)
        assertEquals("东莞市", result[1].city)
    }

    @Test fun wandaMallsOutrankCloserCinemaUnlessCinemaIsRequested() {
        val cinema = candidate("万达影城(莞城旗峰店)", "东莞市", 23.0175, 113.75)
        val mall = candidate("东莞东城万达广场", "东莞市", 23.04, 113.7813)
        val places = listOf(cinema, houjie, mall)
        fun ranked(query: String) = PlaceRanker.rankPlaces(places, parseSearchIntent(query, here), here)
        val general = ranked("万达")
        assertEquals(listOf(mall.place, houjie.place, cinema.place), general.map { it.place })
        assertTrue(general.last().distanceMeters!! < general.first().distanceMeters!!)
        assertEquals(cinema.place, ranked("万达影城").first().place)
    }

    @Test fun matchingCityBeatsEvenACloserOutOfTownExactName() {
        val outside = candidate("万达", "广州市", 23.0401, 113.75)
        val otherProvince = candidate("万达", "长沙市", 23.0402, 113.75, "湖南省")
        val results = PlaceRanker.rankPlaces(listOf(otherProvince, outside, houjie), parseSearchIntent("万达", here), here)
        assertEquals(listOf(houjie.place, outside.place, otherProvince.place), results.map { it.place })
    }

    @Test fun explicitCityOutranksUserCityAndUsesUserDistanceWithinCity() {
        val north = candidate("深圳北万达广场", "深圳", 22.74, 113.92)
        val south = candidate("深圳南万达广场", "深圳市", 22.55, 114.06)
        val places = listOf(dongcheng, south, beijing, north)
        val intent = parseSearchIntent("深圳市万达", here)
        val ranked = PlaceRanker.rankPlaces(places, intent, here)
        assertEquals(listOf(north.place, south.place, dongcheng.place, beijing.place), ranked.map { it.place })
        val saved = here.copy(source = "saved")
        val withoutGps = PlaceRanker.rankPlaces(places, parseSearchIntent("深圳市万达", saved), null)
        assertEquals(south.place, withoutGps.first().place)
        assertTrue(withoutGps.first().distanceMeters!! < 2000)
        val implicit = PlaceRanker.rankPlaces(places, parseSearchIntent("万达", saved), null)
        assertEquals(dongcheng.place, implicit.first().place)
        assertTrue(implicit.first().distanceMeters!! < 5000)
    }

    @Test fun explicitProvinceAndExplicitParkingOverrideLocalDefaults() {
        val province = parseSearchIntent("广东省万达", UserLocation(39.91, 116.45, "北京市", "北京市"))
        assertNull(province.explicitCity)
        val people = listOf(beijing, guangzhou)
        assertEquals(guangzhou.place, PlaceRanker.rankPlaces(people, province, null).first().place)
        val ranked = PlaceRanker.rankPlaces(listOf(dongcheng, parking), parseSearchIntent("停车场", here), here)
        assertEquals(parking.place, ranked.first().place)
    }

    @Test fun realCoordinateSystemsAreAlignedBeforeDistanceComparison() {
        val (lat, lon) = CoordinateConverter.wgs84ToGcj02(here.lat, here.lon)
        val gcj = dongcheng.copy(place = PoiPlace("万达", lat = lat, lon = lon))
        val hits = PlaceRanker.rankPlaces(listOf(houjie, gcj), parseSearchIntent("万达", here), here)
        assertTrue(hits.first().distanceMeters!! < 2)
        assertNull(PlaceRanker.rankPlaces(listOf(gcj), parseSearchIntent("万达"), null).single().distanceMeters)
    }

    @Test fun haversineAndDistanceLabelsUseMetricUnits() {
        assertEquals(111195.0, distanceMeters(0.0, 0.0, 1.0, 0.0), 1.0)
        assertEquals(0.0, distanceMeters(23.0, 113.0, 23.0, 113.0), 0.0)
        assertEquals("650 m", formatDistance(650.15))
        assertEquals("3.2 km", formatDistance(3200.0))
    }

    @Test fun cacheRequiresBothFreshnessAndProximity() {
        val cached = here.copy(timestampMs = 10000L)
        assertTrue(cached.canReuseRegion(here.copy(lat = 23.041), 11000L))
        assertFalse(cached.canReuseRegion(here.copy(lat = 23.08), 11000L))
        assertFalse(cached.canReuseRegion(here, 610001L))
        assertEquals("东莞市", UserLocation(23.04, 113.75).approximateRegion().city)
        assertEquals("", UserLocation(51.5, -0.1).approximateRegion().city)
    }
}
