package com.icar03.localvoice.map

import android.os.Handler
import android.os.Looper
import com.icar03.localvoice.model.CoordinateSystem
import com.icar03.localvoice.model.PoiPlace
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

internal const val MAP_AGENT = "iCAR-Xiaozhi-Voice (Android; com.icar03.localvoice)"

// Photon returns the nearest feature's geometry. Only its labels describe the tapped point.
internal fun PoiPlace.withNearestAddress(nearest: PoiPlace) = copy(name = nearest.name, address = nearest.address)

/** One operation may own two calls. Delivery and cancellation are serialized on the UI thread. */
internal class PlaceRequest {
    private val main = Handler(Looper.getMainLooper())
    private val calls = mutableListOf<Call>()
    private var canceled = false

    fun cancel() {
        canceled = true
        calls.forEach { it.cancel() }
        main.removeCallbacksAndMessages(null)
    }

    fun <T> enqueue(call: Call, parse: (String) -> T, complete: (Result<T>) -> Unit) {
        calls += call
        fun deliver(result: Result<T>) {
            main.post { if (!canceled) complete(result) }
        }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = deliver(networkFailure())
            override fun onResponse(call: Call, response: Response) = deliver(readResponse(parse) { response })
        })
    }
}

private fun <T> networkFailure(): Result<T> =
    Result.failure(SearchServiceException("请求失败，请检查网络后重试"))

private fun <T> readResponse(parse: (String) -> T, maxBytes: Long = 512 * 1024L, open: () -> Response): Result<T> = try {
    open().use {
        if (!it.isSuccessful) throw SearchServiceException(
            if (it.code == 429) "请求过于频繁，请稍后再试" else "服务暂不可用（${it.code}）"
        )
        val body = it.body ?: throw IOException("Missing response")
        if (body.source().request(maxBytes + 1)) throw JSONException("Response too large")
        Result.success(parse(body.string()))
    }
} catch (e: SearchServiceException) {
    Result.failure(e)
} catch (_: JSONException) {
    Result.failure(SearchServiceException("无法读取地点数据，请稍后重试"))
} catch (_: IOException) {
    networkFailure()
}

/** The MCP dispatcher is single threaded. Keep each network call bounded and sanitize errors. */
internal fun <T> Call.fetchForMcp(parse: (String) -> T, timeoutMs: Long = 2500L, maxBytes: Long = 512 * 1024L): Result<T> {
    check(Looper.myLooper() != Looper.getMainLooper()) { "Blocking location request on UI thread" }
    timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
    return readResponse(parse, maxBytes) { execute() }
}

internal object PlaceSearch {
    private const val PHOTON = "https://photon.komoot.io"
    private const val LIMIT = 25
    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .connectTimeout(6, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .build()

    fun request(query: String, biasLat: Double? = null, biasLon: Double? = null): Call {
        val url = "$PHOTON/api/".toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .addQueryParameter("limit", LIMIT.toString())
        if (biasLat != null && biasLon != null && PoiPlace.validCoordinates(biasLat, biasLon)) {
            url.coordinates(biasLat, biasLon)
        }
        return newCall(url)
    }

    fun reverseRequest(lat: Double, lon: Double): Call {
        require(PoiPlace.validCoordinates(lat, lon))
        return newCall("$PHOTON/reverse".toHttpUrl().newBuilder().coordinates(lat, lon))
    }

    private fun HttpUrl.Builder.coordinates(lat: Double, lon: Double) =
        addQueryParameter("lat", lat.toString()).addQueryParameter("lon", lon.toString())

    internal fun newCall(url: HttpUrl.Builder) =
        client.newCall(Request.Builder().url(url.build()).header("User-Agent", MAP_AGENT).build())

    fun provider(key: String) = if (key.isBlank()) "Photon" else "高德"

    fun searchCalls(key: String, intent: SearchIntent): List<Call> = buildList {
        val center = intent.searchCenter
        if (key.isBlank()) {
            add(request(intent.keyword, center?.lat, center?.lon))
        } else {
            if (!intent.isExplicitRegion && center != null) add(AmapWebSearch.aroundRequest(key, intent.keyword, center))
            add(AmapWebSearch.textRequest(key, intent))
        }
    }

    private fun searchPlan(
        key: String, intent: SearchIntent,
        send: (Call, (String) -> List<PlaceCandidate>, (Result<List<PlaceCandidate>>) -> Unit) -> Unit,
        complete: (List<PlaceCandidate>, String?) -> Unit,
    ) {
        val calls = searchCalls(key, intent)
        var pending = calls.size
        val results = mutableListOf<PlaceCandidate>()
        var failure: String? = null
        fun receive(result: Result<List<PlaceCandidate>>) {
            result.onSuccess { results.addAll(it) }.onFailure { failure = it.message }
            if (--pending == 0) complete(results, failure)
        }
        for (call in calls) {
            if (key.isBlank()) send(call, ::parseCandidates, ::receive)
            else send(call, AmapWebSearch::parsePlaces) { result ->
                if (intent.isExplicitRegion && result.isSuccess && result.getOrThrow().size < 3) {
                    pending++
                    send(AmapWebSearch.textRequest(key, intent, restrict = false), AmapWebSearch::parsePlaces, ::receive)
                }
                receive(result)
            }
        }
    }

    fun search(key: String, intent: SearchIntent, complete: (List<PlaceCandidate>, String?) -> Unit): PlaceRequest {
        val operation = PlaceRequest()
        searchPlan(key, intent, operation::enqueue, complete)
        return operation
    }

    fun searchForMcp(key: String, intent: SearchIntent, deadline: Long): Result<List<PlaceCandidate>> {
        var result: Result<List<PlaceCandidate>>? = null
        searchPlan(key, intent, { call, parse, receive ->
            val remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
            receive(if (remaining <= 0) networkFailure() else call.fetchForMcp(parse, minOf(remaining, 2000L)))
        }) { items, error ->
            result = if (items.isEmpty() && error != null) Result.failure(SearchServiceException(error)) else Result.success(items)
        }
        return checkNotNull(result)
    }

    fun reverse(key: String, lat: Double, lon: Double, complete: (PlaceCandidate?, String?) -> Unit): PlaceRequest {
        val operation = PlaceRequest()
        val call = if (key.isBlank()) reverseRequest(lat, lon) else AmapWebSearch.reverseRequest(key, lat, lon)
        operation.enqueue(call, { json ->
            if (key.isBlank()) parseCandidates(json)
            else listOfNotNull(AmapWebSearch.parseReverse(json, lat, lon))
        }) { result -> complete(result.getOrNull()?.firstOrNull(), result.exceptionOrNull()?.message) }
        return operation
    }

    fun parse(json: String) = parseCandidates(json).map { it.place }

    fun parseCandidates(json: String): List<PlaceCandidate> {
        val features = JSONObject(json).getJSONArray("features")
        val results = mutableListOf<PlaceCandidate>()
        for (i in 0 until features.length()) {
            val feature = features.optJSONObject(i) ?: continue
            val geometry = feature.optJSONObject("geometry") ?: continue
            if (geometry.optString("type") != "Point") continue
            val coords = geometry.optJSONArray("coordinates") ?: continue
            val lon = (coords.opt(0) as? Number)?.toDouble() ?: continue
            val lat = (coords.opt(1) as? Number)?.toDouble() ?: continue
            if (!PoiPlace.validCoordinates(lat, lon)) continue

            val properties = feature.optJSONObject("properties") ?: continue
            fun field(key: String) = properties.field(key)
            val street = field("street") + field("housenumber")
            val name = field("name").ifEmpty { street }
            if (name.isBlank()) continue
            val address = (listOf("country", "state", "county", "city", "district", "locality").map(::field) + street)
                .filter { it.isNotBlank() && (it != name || it == street) }.distinct().joinToString(" · ")
            if (results.none { it.place.lat == lat && it.place.lon == lon && it.place.name == name }) {
                val place = PoiPlace(name, address = address, lat = lat, lon = lon, coordinateSystem = CoordinateSystem.WGS84)
                results.add(PlaceCandidate(place, field("state"), field("city").ifBlank { field("county") },
                    field("district").ifBlank { field("locality") }))
            }
            if (results.size == LIMIT) break
        }
        return results
    }
}
