package com.icar03.localvoice

import com.icar03.localvoice.map.PlaceSearch
import com.icar03.localvoice.map.allTilesMissing
import com.icar03.localvoice.map.withNearestAddress
import com.icar03.localvoice.model.CoordinateSystem
import com.icar03.localvoice.model.PoiPlace
import com.icar03.localvoice.nlu.PoiMatcher
import com.icar03.localvoice.nlu.VoiceActionParser
import org.json.JSONException
import org.junit.Assert.*
import org.junit.Test

class PlaceSearchTest {
    private val point = PoiPlace("天安门", address = "北京市 · 东城区", lat = 39.907, lon = 116.391, coordinateSystem = CoordinateSystem.WGS84)

    @Test fun biasRequiresACompleteValidMapCenter() {
        val url = PlaceSearch.request("广场", 39.901, 116.392).request().url
        assertEquals(setOf("q", "limit", "lat", "lon"), url.queryParameterNames)
        assertEquals("39.901", url.queryParameter("lat"))
        assertEquals("116.392", url.queryParameter("lon"))
        for (call in listOf(PlaceSearch.request("广场", 39.9), PlaceSearch.request("广场", Double.NaN, 116.3))) {
            assertEquals(setOf("q", "limit"), call.request().url.queryParameterNames)
        }
    }

    @Test fun reverseSendsOnlyTheTappedCoordinatesAndKeepsThemWhenAddingLabels() {
        val pin = point.copy(name = "", address = "")
        val url = PlaceSearch.reverseRequest(pin.lat!!, pin.lon!!).request().url
        assertEquals("https://photon.komoot.io/reverse?lat=39.907&lon=116.391", url.toString())
        val response = """{"features":[{"geometry":{"type":"Point","coordinates":[116.392,39.908]},
          "properties":{"name":"天安门","city":"北京市","district":"东城区"}}]}"""
        val nearest = PlaceSearch.parse(response).single()
        assertNotEquals(pin.lat, nearest.lat)
        assertEquals(point, pin.withNearestAddress(nearest))
    }

    @Test fun emptyTileCountersDoNotDisableMapTaps() {
        assertFalse(allTilesMissing(0, 0))
        assertFalse(allTilesMissing(5, 3))
        assertTrue(allTilesMissing(5, 5))
    }

    @Test fun queryIsEncodedAndDoesNotAttachPersonalCoordinates() {
        val query = "北京 南站 & #2/?"
        val url = PlaceSearch.request(query).request().url
        assertEquals(query, url.queryParameter("q"))
        assertEquals(setOf("q", "limit"), url.queryParameterNames)
        assertTrue(url.isHttps)
    }

    @Test fun geoJsonLongitudeComesFirstAndDistinctAddressIsPreserved() {
        val feature = """{"geometry":{"type":"Point","coordinates":[116.391,39.907]},
          "properties":{"name":"天安门","state":"北京市","city":"北京市","district":"东城区"}}"""
        val json = """{"features":[$feature,$feature,
          {"geometry":{"type":"Point","coordinates":[0,0]},"properties":{"street":"建国路","housenumber":"1号"}}
        ]}"""
        val results = PlaceSearch.parse(json)
        assertEquals(2, results.size)
        assertEquals(point, results.first())
        assertEquals("建国路1号", results.last().name)
        assertEquals("建国路1号", results.last().address)
    }

    @Test fun invalidAndPartialHitsCannotBecomeDestinations() {
        val json = """{"features":[
          {"geometry":{"type":"Point","coordinates":[116]},"properties":{"name":"缺少纬度"}},
          {"geometry":{"type":"Point","coordinates":[116,-91]},"properties":{"name":"越界"}},
          {"geometry":{"type":"Point","coordinates":[181,41]},"properties":{"name":"越界"}},
          {"geometry":{"type":"Point","coordinates":[null,41]},"properties":{"name":"空值"}},
          {"geometry":{"type":"Point","coordinates":[100,40]},"properties":{}},
          {"geometry":{"type":"LineString","coordinates":[110,40]},"properties":{"name":"非点"}}
        ]}"""
        assertTrue(PlaceSearch.parse(json).isEmpty())
        assertTrue(PlaceSearch.parse("""{"features":[]}""").isEmpty())
    }

    @Test(expected = JSONException::class)
    fun malformedResponseIsNotReportedAsZeroMatches() {
        PlaceSearch.parse("""{"error":"unavailable"}""")
    }

    @Test fun oldPlacesAndMapPinsKeepTheirDatumAcrossSaveAndVoiceMatching() {
        val legacy = PoiMatcher.fromJson("""[{"name":"旧地点","lat":30,"lon":115}]""").single()
        assertEquals(0, legacy.coordinateSystem.amapDev)
        val places = listOf(legacy, point)
        val restored = PoiMatcher.fromJson(PoiMatcher.toJson(places))
        assertEquals(places, restored)
        assertEquals(1, restored.last().coordinateSystem.amapDev)
        val parsed = VoiceActionParser.parseWithRules("导航去天安门", PoiMatcher(restored)).actions.single()
        assertEquals("WGS84", parsed.params["coordinateSystem"])
        assertEquals(point.lat, parsed.params["lat"])
        assertEquals(point.lon, parsed.params["lon"])
    }

    @Test fun changingOrClearingCoordinatesDropsTheOldAddressAndGpsSource() {
        assertEquals(point, point.withManualPoint(parseCoordinates("39.9070，116.391")))
        assertEquals(PoiPlace(point.name), point.withManualPoint(null))
        assertEquals(PoiPlace(point.name, lat = 31.0, lon = 120.0), point.withManualPoint(31.0 to 120.0))
    }
}
