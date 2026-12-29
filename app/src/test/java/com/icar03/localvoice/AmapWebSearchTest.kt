package com.icar03.localvoice

import com.icar03.localvoice.map.*
import com.icar03.localvoice.model.CoordinateSystem
import com.icar03.localvoice.model.PoiPlace
import org.junit.Assert.*
import org.junit.Test

class AmapWebSearchTest {
    @Test fun ipUsesOnlyKeyAndConvertsRectangleMidpointToWgs84() {
        val url = AmapWebSearch.ipRequest(key).request().url
        assertEquals("https://restapi.amap.com/v3/ip?key=test-only", url.toString())
        val ip = AmapWebSearch.parseIp("""{"status":"1","province":"广东省","city":"东莞市",
            "rectangle":"113.6,22.9;113.9,23.1"}""")!!
        val (lat, lon) = CoordinateConverter.gcj02ToWgs84(23.0, 113.75)
        assertEquals(lat, ip.lat, 0.000001)
        assertEquals(lon, ip.lon, 0.000001)
        assertEquals("东莞市", ip.city)
        assertEquals("广东省", ip.province)
        assertEquals("ip", ip.source)
        assertTrue(ip.timestampMs > 0)
    }

    @Test fun ipHandlesMunicipalitiesMalformedRectanglesAndUnknownRegions() {
        val municipality = AmapWebSearch.parseIp("""{"status":"1","province":"北京市","city":[],"rectangle":[]}""")!!
        assertEquals("北京市", municipality.city)
        assertEquals(39.9, municipality.lat, 0.2)
        val city = AmapWebSearch.parseIp("""{"status":"1","province":[],"city":"深圳市","rectangle":"bad"}""")!!
        assertEquals("广东省", city.province)
        assertEquals(114.0, city.lon, 0.2)
        assertNull(AmapWebSearch.parseIp("""{"status":"1","province":[],"city":[],"rectangle":[]}"""))
        assertNull(AmapWebSearch.parseIp("""{"status":"1","city":"未知城市","rectangle":"300,91;300,92"}"""))
        assertThrows(SearchServiceException::class.java) { AmapWebSearch.parseIp("""{"status":"0","infocode":"10001"}""") }
    }

    @Test fun ipBiasTargetsTheLocalCityAndNeverLabelsDistanceAsFromTheVehicle() {
        val ip = AmapWebSearch.parseIp("""{"status":"1","province":"广东省","city":"东莞市","rectangle":[]}""")!!
        val intent = voiceSearchIntent("远大", ip)
        val (nearby, text) = PlaceSearch.searchCalls(key, intent).map { it.request().url }
        assertEquals("东莞市", text.queryParameter("city"))
        assertEquals("远大", nearby.queryParameter("keywords"))
        assertNotNull(nearby.queryParameter("location"))
        val hits = listOf(
            PlaceCandidate(PoiPlace("远大广场", lat = 39.9, lon = 116.4), "北京市", "北京市"),
            PlaceCandidate(PoiPlace("远大城市广场", lat = 23.03, lon = 113.75), "广东省", "东莞市")
        )
        assertEquals("东莞市", PlaceRanker.rankPlaces(hits, intent, null).first().city)
        assertEquals("距城市中心", intent.distanceOrigin(null, ip.timestampMs))
        assertEquals("距目标区域中心", voiceSearchIntent("深圳远大", ip).distanceOrigin(null, ip.timestampMs))
        assertEquals("距当前位置", intent.distanceOrigin(ip.copy(source = "gps"), ip.timestampMs))
    }

    @Test fun drivingRequestUsesGcjLongitudeFirstAndSixDecimals() {
        val url = AmapWebSearch.drivingRequest(key, 23.04, 113.75, 23.1234567, 113.796).request().url
        assertEquals("restapi.amap.com", url.host)
        assertEquals("/v3/direction/driving", url.encodedPath)
        assertEquals(setOf("key","origin","destination","extensions","strategy"), url.queryParameterNames)
        assertEquals(key, url.queryParameter("key"))
        assertEquals("113.750000,23.040000", url.queryParameter("origin"))
        assertEquals("113.796000,23.123457", url.queryParameter("destination"))
        assertEquals("all", url.queryParameter("extensions"))
        assertEquals("0", url.queryParameter("strategy"))
    }

    @Test fun drivingAggregatesKnownTrafficSegmentsAcrossStepsOfFirstPath() {
        val route = AmapWebSearch.parseDriving("""{"status":"1","route":{"paths":[
            {"distance":"4900","duration":"1080","traffic_lights":"7","tolls":"12.0","strategy":"速度优先",
             "steps":[{"tmcs":[{"status":"畅通","distance":"3000"},{"status":"缓行","distance":100}]},
                      {"tmcs":[{"status":"畅通","distance":"1200"},{"status":"拥堵","distance":"400"},
                               {"status":"严重拥堵","distance":"150"},{"status":"未知","distance":"50"}]}]},
            {"distance":"10000","duration":"1200"}]}}""")!!
        assertEquals(DrivingRouteInfo(4900,1080,7,12,"速度优先",4200,100,400,150), route)
        val text = route.summary()
        for (part in listOf("4.9 公里","18 分钟","7 个红绿灯","12 元","畅通 4.2","缓行 0.1","拥堵 0.4","严重拥堵")) {
            assertTrue(text, part in text)
        }
    }

    @Test fun absentTrafficNeverImpliesClearRoadsOrZeroDuration() {
        val route = AmapWebSearch.parseDriving("""{"status":"1","route":{"paths":[{"distance":50,"duration":15,
            "traffic_lights":[],"tolls":[],"strategy":[],"steps":[{},{"tmcs":[{},{"status":"畅通","distance":-1}]}]}]}}""")!!
        assertTrue("暂无分段实时路况" in route.summary())
        assertFalse("畅通" in route.summary())
        assertNull(AmapWebSearch.parseDriving("""{"status":"1","route":{"paths":[]}}"""))
        assertNull(AmapWebSearch.parseDriving("""{"status":"1","route":{"paths":[{"distance":100}]}}"""))
        assertThrows(SearchServiceException::class.java) { AmapWebSearch.parseDriving("""{"status":"0","infocode":"10003"}""") }
    }

    private val key = "test-only"
    private val local = UserLocation(23.04, 113.75, "广东省", "东莞市")
    private val poi = """{"id":"A01","name":"东城万达广场","location":"113.795,23.028",
        "pname":"广东省","cityname":"东莞市","adname":"东城街道","address":"东纵路1号"}"""

    @Test fun localSearchMergesNearbyAndCityBiasedTextWithoutSharingCoordinatesWithText() {
        val calls = PlaceSearch.searchCalls(key, parseSearchIntent("万达", local))
        assertEquals(2, calls.size)
        val (around, text) = calls.map { it.request().url }
        for (url in listOf(around, text)) {
            assertTrue(url.isHttps)
            assertEquals("restapi.amap.com", url.host)
            assertEquals(key, url.queryParameter("key"))
            assertEquals("万达", url.queryParameter("keywords"))
            assertEquals("15", url.queryParameter("offset"))
            assertEquals("base", url.queryParameter("extensions"))
        }
        assertEquals("/v3/place/around", around.encodedPath)
        assertEquals("50000", around.queryParameter("radius"))
        assertEquals("distance", around.queryParameter("sortrule"))
        assertNull(around.queryParameter("city"))
        val (lon, lat) = around.queryParameter("location")!!.split(',').map(String::toDouble)
        val expected = CoordinateConverter.wgs84ToGcj02(local.lat, local.lon)
        assertEquals(expected.first, lat, 0.000001)
        assertEquals(expected.second, lon, 0.000001)
        assertEquals("/v3/place/text", text.encodedPath)
        assertEquals("东莞市", text.queryParameter("city"))
        assertEquals("false", text.queryParameter("citylimit"))
        assertNull(text.queryParameter("location"))
    }

    @Test fun explicitCityUsesStrictTextAndUnknownRegionSendsNoEmptyParameters() {
        val intent = parseSearchIntent("深圳市万达", local)
        val url = PlaceSearch.searchCalls(key, intent).single().request().url
        assertEquals("深圳市", url.queryParameter("city"))
        assertEquals("true", url.queryParameter("citylimit"))
        assertEquals("万达", url.queryParameter("keywords"))
        assertEquals("false", AmapWebSearch.textRequest(key, intent, false).request().url.queryParameter("citylimit"))
        val generic = PlaceSearch.searchCalls(key, parseSearchIntent("酒店 & 餐厅")).single().request().url
        assertEquals(setOf("keywords", "offset", "extensions", "key"), generic.queryParameterNames)
        assertEquals("酒店 & 餐厅", generic.queryParameter("keywords"))
    }

    @Test fun textAndAroundUseSameGcjParserAndDeduplicateById() {
        val text = AmapWebSearch.parsePlaces("""{"status":"1","pois":[$poi]}""")
        val around = AmapWebSearch.parsePlaces("""{"status":"1","pois":[$poi],"suggestion":{},"count":"1"}""")
        val place = text.single()
        assertEquals("东莞市", place.city)
        assertEquals("东城街道", place.district)
        assertEquals("广东省东莞市东城街道东纵路1号", place.place.address)
        assertEquals(23.028, place.place.lat!!, 0.0)
        assertEquals(113.795, place.place.lon!!, 0.0)
        assertEquals(CoordinateSystem.GCJ02, place.place.coordinateSystem)
        assertEquals(1, PlaceRanker.rankPlaces(text + around, parseSearchIntent("万达", local), local).size)
    }

    @Test fun emptyArrayFieldsAreIgnoredAndInvalidCoordinatesAreDiscarded() {
        val results = AmapWebSearch.parsePlaces("""{"status":"1","pois":[
            {"name":"门店","location":"116.3,39.9","pname":"北京市","cityname":"北京市","adname":[],"address":[]},
            {"location":"110,23","name":[]},{"name":"无位置","location":[]},{"name":"缺纬度","location":"110"},
            {"name":"越界","location":"45,120"},{"name":"无效","location":"NaN,25"}]}""")
        assertEquals("北京市", results.single().place.address)
    }

    @Test fun reverseConvertsBeforeRequestAndKeepsExactPinAndStreet() {
        val url = AmapWebSearch.reverseRequest(key, 31.2304, 121.4737).request().url
        assertEquals("/v3/geocode/regeo", url.encodedPath)
        assertEquals(setOf("key", "extensions", "location"), url.queryParameterNames)
        assertEquals("121.478223,31.228458", url.queryParameter("location"))
        val json = """{"status":"1","regeocode":{"formatted_address":"上海市黄浦区人民大道100号",
          "addressComponent":{"province":"上海市","city":[],"district":"黄浦区","building":{"name":[]},
            "streetNumber":{"street":"人民大道","number":"100号","location":"121.4,31.2"}}}}"""
        val hit = requireNotNull(AmapWebSearch.parseReverse(json, 31.2304, 121.4737))
        assertEquals("上海市", hit.city)
        assertEquals(PoiPlace("人民大道100号", address = "上海市黄浦区人民大道100号", lat = 31.2304,
            lon = 121.4737, coordinateSystem = CoordinateSystem.WGS84), hit.place)
        assertNull(AmapWebSearch.parseReverse("""{"status":"1","regeocode":[]}""", 0.0, 0.0))
    }

    @Test fun reversePrefersBuildingAndCanAssembleAddress() {
        val json = """{"status":"1","regeocode":{"addressComponent":{"province":"广东省","city":"东莞市",
            "district":[],"township":"莞城街道","building":{"name":"市民中心"}}}}"""
        val result = AmapWebSearch.parseReverse(json, 23.04, 113.75)!!
        assertEquals("市民中心", result.place.name)
        assertEquals("莞城街道", result.district)
        assertEquals("广东省东莞市莞城街道市民中心", result.place.address)
    }

    @Test fun invalidPlatformKeyAndQuotaExplainHowToRecoverWithoutEchoingSecrets() {
        for ((code, hint) in mapOf("10001" to "无效", "10009" to "Web服务", "10003" to "配额")) {
            val json = """{"status":"0","infocode":"$code","info":"$key"}"""
            val error = assertThrows(SearchServiceException::class.java) { AmapWebSearch.parsePlaces(json) }
            assertTrue(error.message!!.contains(hint))
            assertFalse(error.message!!.contains(key))
            assertThrows(SearchServiceException::class.java) { AmapWebSearch.parseReverse(json, 23.0, 113.0) }
        }
    }

    @Test fun photonUsesTargetCenterAndExposesAdministrativeFields() {
        val url = PlaceSearch.searchCalls("", parseSearchIntent("深圳万达", local)).single().request().url
        assertEquals("photon.komoot.io", url.host)
        assertEquals("万达", url.queryParameter("q"))
        assertEquals("25", url.queryParameter("limit"))
        assertEquals(22.55, url.queryParameter("lat")!!.toDouble(), 0.03)
        assertEquals(114.05, url.queryParameter("lon")!!.toDouble(), 0.03)
        assertNull(url.queryParameter("key"))
        val json = """{"features":[{"geometry":{"type":"Point","coordinates":[113.8,23.03]},
            "properties":{"name":"万达","state":"广东省","city":"东莞市","district":"东城街道"}}]}"""
        val candidate = PlaceSearch.parseCandidates(json).single()
        assertEquals("东莞市", candidate.city)
        assertEquals("广东省", candidate.province)
        assertEquals("东城街道", candidate.district)
        assertEquals(CoordinateSystem.WGS84, candidate.place.coordinateSystem)
    }
}
