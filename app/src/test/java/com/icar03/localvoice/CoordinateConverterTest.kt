package com.icar03.localvoice

import com.icar03.localvoice.car.resolveBroadcastCoordinates
import com.icar03.localvoice.map.CoordinateConverter.gcj02ToWgs84
import com.icar03.localvoice.map.CoordinateConverter.wgs84ToGcj02
import com.icar03.localvoice.map.mapCoordinates
import com.icar03.localvoice.model.CoordinateSystem
import com.icar03.localvoice.model.PoiPlace
import kotlin.math.hypot
import org.junit.Assert.*
import org.junit.Test

class CoordinateConverterTest {
    private val shanghai = PoiPlace("上海", lat = 31.2304, lon = 121.4737, coordinateSystem = CoordinateSystem.WGS84)
    private val amap = PoiPlace("上海", lat = 31.228458, lon = 121.478223)

    @Test fun knownPointsMatchBothDatums() {
        val (lat, lon) = wgs84ToGcj02(39.908823, 116.397470)
        assertEquals(39.910226, lat, 0.000005)
        assertEquals(116.403714, lon, 0.000005)
        val (mapLat, mapLon) = amap.mapCoordinates()
        assertEquals(31.2304, mapLat, 0.000005)
        assertEquals(121.4737, mapLon, 0.000005)
        assertEquals(31.2304 to 121.4737, shanghai.mapCoordinates())
        assertEquals(31.228458, amap.lat!!, 0.0)
        assertEquals(CoordinateSystem.GCJ02, amap.coordinateSystem)
    }

    @Test fun mainlandAndHainanRoundTripWithinTwoMeters() {
        val points = listOf(39.908823 to 116.397470, 31.2304 to 121.4737, 22.5431 to 114.0579,
            43.8256 to 87.6168, 20.044 to 110.199, 29.65 to 91.1, 45.75 to 126.63, 35.0 to 105.0)
        for ((lat, lon) in points) {
            val (gcjLat, gcjLon) = wgs84ToGcj02(lat, lon)
            assertNotEquals(lat to lon, gcjLat to gcjLon)
            val (backLat, backLon) = gcj02ToWgs84(gcjLat, gcjLon)
            assertTrue("$lat,$lon", hypot(backLat - lat, backLon - lon) * 112000 < 2)
        }
    }

    @Test fun foreignAndNonMainlandCoordinatesPassThroughEvenInsideBoundingBox() {
        val points = listOf(0.0 to 0.0, 51.5074 to -0.1278, 35.6762 to 139.6503, 37.5665 to 126.978,
            21.0285 to 105.8542, 22.3193 to 114.1694, 22.1987 to 113.5439, 25.033 to 121.5654)
        for ((lat, lon) in points) {
            assertEquals(lat to lon, wgs84ToGcj02(lat, lon))
            assertEquals(lat to lon, gcj02ToWgs84(lat, lon))
        }
    }

    @Test fun broadcastConvertsGpsOnlyAndAlwaysUsesDevZero() {
        val gps = requireNotNull(resolveBroadcastCoordinates(shanghai))
        val manual = requireNotNull(resolveBroadcastCoordinates(amap))
        assertEquals(0, gps.dev)
        assertEquals(0, manual.dev)
        assertEquals(31.228458, manual.lat, 0.0)
        assertEquals(121.478223, manual.lon, 0.0)
        assertEquals(manual.lat, gps.lat, 0.000005)
        assertEquals(manual.lon, gps.lon, 0.000005)
        assertNull(resolveBroadcastCoordinates(PoiPlace("家")))
    }

    @Test(expected = IllegalArgumentException::class)
    fun partialDestinationCannotSilentlyBecomeKeywordSearch() {
        resolveBroadcastCoordinates(PoiPlace("公司", lon = 120.0))
    }
}
