package com.icar03.localvoice

import com.icar03.localvoice.car.navigationExtras
import com.icar03.localvoice.car.resolveForNavigation
import com.icar03.localvoice.map.PlaceCandidate
import com.icar03.localvoice.map.PlaceContextProvider
import com.icar03.localvoice.map.UserLocation
import com.icar03.localvoice.model.CoordinateSystem
import com.icar03.localvoice.model.PoiPlace
import com.icar03.localvoice.nlu.PoiMatcher
import com.icar03.localvoice.nlu.VoiceActionParser
import org.junit.Assert.*
import org.junit.Test
import java.net.SocketTimeoutException

class AmapNavigationTest {
    private val mall = PoiPlace("远大城市广场", lat = 22.94, lon = 113.93)
    private val queries = mutableListOf<Pair<String, Int>>()
    private val provider = object : PlaceContextProvider {
        override var hasAmapKey = true
        var result = Result.success(listOf(PlaceCandidate(mall)))
        override fun searchPlaces(query: String, limit: Int): Result<List<PlaceCandidate>> {
            queries += query to limit
            return result
        }
        override fun currentLocation(): UserLocation? = error("unexpected location request")
        override fun trafficOrigin(): UserLocation? = error("unexpected traffic request")
        override fun checkTraffic(origin: UserLocation, destination: PoiPlace): Result<String> = error("unexpected route")
    }

    private fun broadcast(place: PoiPlace) = navigationExtras(place.resolveForNavigation(provider))

    @Test fun defaultExampleUsesActualNameAndSendsFirstGcjResultDirectly() {
        val example = PoiMatcher.defaultPlaces().first { it.name == mall.name }
        val extras = broadcast(example)
        assertEquals(listOf(mall.name to 1), queries)
        assertEquals(10038, extras["KEY_TYPE"])
        assertEquals(0, extras["DEV"])
        assertEquals(mall.lat, extras["LAT"])
        assertEquals(mall.lon, extras["LON"])
        assertEquals(mall.name, extras["POINAME"])
        assertFalse(example.hasCoordinates)
    }

    @Test fun timeoutAndEmptyResultsFallBackToCompleteKeywordProtocol() {
        val expected = mapOf("KEY_TYPE" to 10036, "KEYWORDS" to mall.name, "EXTRA_KEYWORD" to mall.name,
            "POINAME" to mall.name, "DEV" to 0, "EXTRA_DEV" to 0, "IS_START_NAVI" to 1, "EXTRA_IS_SHOW_LIST" to 1)
        provider.result = Result.failure(SocketTimeoutException())
        assertEquals(expected, broadcast(PoiPlace(mall.name)))
        provider.result = Result.success(emptyList())
        assertEquals(expected, broadcast(PoiPlace(mall.name)))
        assertEquals(expected, navigationExtras(PoiPlace(mall.name).resolveForNavigation(null)))
        provider.hasAmapKey = false
        assertEquals(expected, broadcast(PoiPlace(mall.name)))
        assertEquals(2, queries.size)
    }

    @Test fun emptyOrLegacyHomeAndWorkUseOemFavoritesWithoutWebSearch() {
        val matcher = PoiMatcher()
        for ((alias, dest) in mapOf("回家" to 0, "去公司" to 1)) {
            val saved = matcher.match(alias)!!.place
            val expected = mapOf("KEY_TYPE" to 10040, "DEST" to dest, "IS_START_NAVI" to 1)
            assertEquals(expected, broadcast(saved))
            assertEquals(expected, broadcast(saved.copy(address = "  ")))
            assertEquals(expected, broadcast(PoiPlace(alias)))
        }
        assertTrue(queries.isEmpty())
    }

    @Test fun realAddressOnGenericNameUsesAddressEvenWhenFallingBack() {
        val address = "东莞市大朗镇远大城市广场"
        val company = PoiPlace("公司", address = address)
        assertEquals(10038, broadcast(company)["KEY_TYPE"])
        assertEquals(listOf(address to 1), queries)
        provider.result = Result.failure(SocketTimeoutException())
        val fallback = broadcast(company)
        assertEquals(10036, fallback["KEY_TYPE"])
        assertEquals(address, fallback["EXTRA_KEYWORD"])
        assertFalse("DEST" in fallback)
    }

    @Test fun coordinatesAlwaysWinAndCannotBeOverwrittenBySearch() {
        val home = PoiPlace("家", address = "已保存位置", lat = 22.9, lon = 113.9, coordinateSystem = CoordinateSystem.WGS84)
        assertSame(home, home.resolveForNavigation(provider))
        assertEquals(10038, broadcast(home)["KEY_TYPE"])
        assertNotEquals(home.lon, broadcast(home)["LON"])
        assertTrue(queries.isEmpty())
    }

    @Test fun localRulesResolveAliasesAndRecoverSavedAddressBeforeExecutingNavigation() {
        val company = PoiPlace("公司", aliases = listOf("单位"), address = "东莞市大朗镇远大城市广场")
        val matcher = PoiMatcher(listOf(company))
        val action = VoiceActionParser.parseWithRules("导航去单位", matcher).actions.single()
        val resolved = action.resolveLocalNavigation(matcher, provider)
        assertEquals(listOf(company.address to 1), queries)
        assertEquals("单位", resolved.params["rawQuery"])
        assertEquals(mall.name, resolved.params["destination"])
        assertEquals(mall.lat, resolved.params["lat"])
        assertEquals(mall.lon, resolved.params["lon"])
        assertEquals("GCJ02", resolved.params["coordinateSystem"])
        assertSame(resolved, resolved.resolveLocalNavigation(matcher, provider))
        assertEquals(1, queries.size)
    }
}
