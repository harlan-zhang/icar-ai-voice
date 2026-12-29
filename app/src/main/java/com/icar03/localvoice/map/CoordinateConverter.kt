package com.icar03.localvoice.map

import com.icar03.localvoice.model.CoordinateSystem
import com.icar03.localvoice.model.PoiPlace
import java.io.DataInputStream
import kotlin.math.*

/** All coordinate pairs are (latitude, longitude). Conversion never changes the saved point. */
internal object CoordinateConverter {
    private const val AXIS = 6378245.0
    private const val ECCENTRICITY_SQUARED = 0.006693421622965943

    // Natural Earth 1:10m CHN rings. A bounding box alone would also offset Seoul and Hanoi.
    private val rings by lazy {
        val data = checkNotNull(javaClass.getResourceAsStream("/gcj-region.bin"))
        DataInputStream(data.buffered()).use { input ->
            List(input.readInt()) { FloatArray(input.readInt() * 2) { input.readFloat() } }
        }
    }

    private fun inMainland(lat: Double, lon: Double): Boolean {
        if (lat !in 15.0..54.0 || lon !in 73.0..135.0) return false
        var inside = false
        for (ring in rings) {
            // Closed rings include the first vertex again at the end.
            for (i in 2 until ring.size step 2) {
                val y1 = ring[i - 2].toDouble()
                val y2 = ring[i].toDouble()
                if ((y1 > lat) == (y2 > lat)) continue
                val x1 = ring[i - 1].toDouble()
                val x2 = ring[i + 1].toDouble()
                if (lon < x1 + (x2 - x1) * (lat - y1) / (y2 - y1)) inside = !inside
            }
        }
        return inside
    }

    fun wgs84ToGcj02(lat: Double, lon: Double): Pair<Double, Double> =
        if (inMainland(lat, lon)) project(lat, lon) else lat to lon

    fun gcj02ToWgs84(lat: Double, lon: Double): Pair<Double, Double> {
        if (!inMainland(lat, lon)) return lat to lon
        var guessLat = lat
        var guessLon = lon
        repeat(8) {
            val (projectedLat, projectedLon) = project(guessLat, guessLon)
            val errorLat = projectedLat - lat
            val errorLon = projectedLon - lon
            guessLat -= errorLat
            guessLon -= errorLon
            if (max(abs(errorLat), abs(errorLon)) < 1e-8) return guessLat to guessLon
        }
        return guessLat to guessLon
    }

    private fun project(lat: Double, lon: Double): Pair<Double, Double> {
        val x = lon - 105.0
        val y = lat - 35.0
        val common = (20 * sin(6 * x * PI) + 20 * sin(2 * x * PI)) * 2 / 3
        val north = -100 + 2 * x + 3 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * sqrt(abs(x)) +
            common + (20 * sin(y * PI) + 40 * sin(y * PI / 3) +
            160 * sin(y * PI / 12) + 320 * sin(y * PI / 30)) * 2 / 3
        val east = 300 + x + 2 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * sqrt(abs(x)) +
            common + (20 * sin(x * PI) + 40 * sin(x * PI / 3) +
            150 * sin(x * PI / 12) + 300 * sin(x * PI / 30)) * 2 / 3
        val angle = Math.toRadians(lat)
        val factor = 1 - ECCENTRICITY_SQUARED * sin(angle) * sin(angle)
        val radius = AXIS / sqrt(factor)
        val meridian = radius * (1 - ECCENTRICITY_SQUARED) / factor
        return lat + Math.toDegrees(north / meridian) to lon + Math.toDegrees(east / (radius * cos(angle)))
    }
}

internal fun PoiPlace.mapCoordinates(): Pair<Double, Double> {
    val latitude = requireNotNull(lat)
    val longitude = requireNotNull(lon)
    return if (coordinateSystem == CoordinateSystem.GCJ02) CoordinateConverter.gcj02ToWgs84(latitude, longitude)
    else latitude to longitude
}
