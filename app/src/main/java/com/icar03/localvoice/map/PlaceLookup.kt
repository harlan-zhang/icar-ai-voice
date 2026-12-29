package com.icar03.localvoice.map

import android.content.Context
import com.icar03.localvoice.MainActivity
import com.icar03.localvoice.R
import com.icar03.localvoice.ui.*

/** Each visible query owns its calls. Late region details only re-sort the retained candidates. */
internal class PlaceLookup(
    private val host: MainActivity,
    private val show: (List<PlaceCandidate>, String?, Boolean) -> Unit,
) {
    private var request: PlaceRequest? = null
    private var query = ""
    private var mapCenter: UserLocation? = null
    private var reference: UserLocation? = null
    private var hits = emptyList<PlaceCandidate>()
    private var warning: String? = null
    private var waitingForCity = false
    val provider get() = PlaceSearch.provider(host.prefs.amapWebKey)
    val distanceOrigin get() = intent().distanceOrigin(host.deviceLocation.current, System.currentTimeMillis())

    fun cancel() {
        request?.cancel()
        request = null
        query = ""
        waitingForCity = false
        hits = emptyList()
    }

    fun search(text: String, bias: Pair<Double, Double>? = null) {
        if (text == query && request != null) return
        cancel()
        query = text
        mapCenter = bias?.let { (lat, lon) -> UserLocation(lat, lon, source = "map").approximateRegion() }
        reference = host.deviceLocation.reference
        submit()
    }

    private fun intent() = parseSearchIntent(query, reference ?: mapCenter)

    private fun submit() {
        request?.cancel()
        hits = emptyList()
        warning = null
        show(emptyList(), null, true)
        waitingForCity = host.deviceLocation.resolvingIp && !intent().isExplicitRegion
        if (waitingForCity) return
        request = PlaceSearch.search(host.prefs.amapWebKey, intent()) { items, error ->
            request = null
            if (host.isDestroyed || host.isFinishing) return@search
            hits = items
            warning = if (error != null && hits.isNotEmpty()) "部分结果不可用 · $error" else error
            render()
        }
    }

    fun locationChanged() {
        if (query.isEmpty()) return
        val old = reference
        reference = host.deviceLocation.reference
        if (waitingForCity && !host.deviceLocation.resolvingIp) return submit()
        if (reference == old) return
        if (old?.source != reference?.source && !intent().isExplicitRegion) submit()
        else if (hits.isNotEmpty()) render()
    }

    private fun render() {
        val ranked = PlaceRanker.rankPlaces(hits, intent(), host.deviceLocation.current)
        show(ranked, warning, false)
    }
}

internal fun Context.candidateRow(candidate: PlaceCandidate) = column().apply {
    pad(12, 10)
    val place = candidate.place
    tag = place
    put(row().apply {
        flex(label(place.name, bold = true).limit(2).apply { leading(R.drawable.ic_pin, Ink.action) })
        candidate.distanceMeters?.let { put(note(formatDistance(it), Ink.action), gap = 6) }
    })
    put(note(place.address.ifBlank { place.coordinateText }).limit(2), gap = 5)
}
