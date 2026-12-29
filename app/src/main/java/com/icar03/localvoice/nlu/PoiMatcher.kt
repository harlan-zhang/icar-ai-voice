package com.icar03.localvoice.nlu

import com.icar03.localvoice.model.CoordinateSystem
import com.icar03.localvoice.model.PoiMatch
import com.icar03.localvoice.model.PoiPlace
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

/**
 * Offline fuzzy POI matcher so slight verbal mistakes (e.g. "远大生活广场" -> "远大城市广场")
 * are corrected against the driver's saved places even with zero network connectivity.
 */
class PoiMatcher(initialPlaces: List<PoiPlace> = defaultPlaces()) {

    @Volatile
    private var places: List<PoiPlace> = initialPlaces

    fun getPlaces(): List<PoiPlace> = places

    fun setPlaces(newPlaces: List<PoiPlace>) {
        places = newPlaces.filter { it.name.isNotBlank() }
    }

    fun match(rawQuery: String, minScore: Double = 0.52): PoiMatch? {
        val query = normalizeQuery(rawQuery)
        if (query.length < 2) return null

        var best: PoiMatch? = null
        for (place in places) {
            val candidates = buildList {
                add(place.name)
                addAll(place.aliases)
            }
            for (cand in candidates) {
                val normCand = normalizeName(cand)
                if (normCand.isEmpty()) continue
                val score = similarity(query, normCand)
                if (score >= minScore && (best == null || score > best.score)) {
                    best = PoiMatch(place = place, score = score, matchedTerm = cand)
                }
            }
        }
        return best
    }

    companion object {
        private val NAV_PREFIXES = listOf(
            "帮我导航到", "帮我导航去", "我要导航到", "我要导航去",
            "请导航到", "请导航去", "导航到", "导航去", "导航",
            "带我去", "带我到", "去一下", "我想去", "我要去", "去", "到"
        )

        private val PUNCT_REGEX = Regex("[\\s,，。、；;！!？?\"'“”‘’()（）·\\-]")

        fun normalizeName(text: String): String =
            PUNCT_REGEX.replace(text.trim(), "").lowercase()

        internal fun indexOfName(places: List<PoiPlace>, name: String, excluding: Int? = null): Int {
            val target = normalizeName(name)
            return places.indices.firstOrNull { it != excluding && normalizeName(places[it].name) == target } ?: -1
        }

        internal fun cleanAliases(name: String, aliases: List<String>): List<String> {
            val seen = mutableSetOf("", normalizeName(name))
            return aliases.map { it.trim() }.filter { seen.add(normalizeName(it)) }
        }

        fun normalizeQuery(text: String): String {
            var s = normalizeName(text)
            for (prefix in NAV_PREFIXES) {
                if (s.startsWith(prefix) && s.length > prefix.length) {
                    s = s.removePrefix(prefix)
                    break
                }
            }
            return s
        }

        fun similarity(a: String, b: String): Double {
            if (a.isEmpty() || b.isEmpty()) return 0.0
            if (a == b) return 1.0
            if (b.contains(a) || a.contains(b)) {
                val shorter = min(a.length, b.length).toDouble()
                val longer = max(a.length, b.length).toDouble()
                return (0.82 + 0.18 * (shorter / longer)).coerceAtMost(0.99)
            }

            val maxLen = max(a.length, b.length).toDouble()
            val levSim = 1.0 - (levenshtein(a, b).toDouble() / maxLen)
            val lcsSim = lcsLength(a, b).toDouble() / maxLen
            val charDice = charDice(a, b)
            val anchorBonus = computeAnchorBonus(a, b)

            return (0.35 * levSim + 0.35 * lcsSim + 0.20 * charDice + 0.10 * anchorBonus)
                .coerceIn(0.0, 0.99)
        }

        private fun computeAnchorBonus(a: String, b: String): Double {
            val minLen = min(a.length, b.length)
            var prefix = 0
            while (prefix < minLen && a[prefix] == b[prefix]) prefix++
            var suffix = 0
            while (suffix < minLen - prefix && a[a.length - 1 - suffix] == b[b.length - 1 - suffix]) suffix++
            return ((prefix + suffix).toDouble() / max(a.length, b.length).toDouble()).coerceIn(0.0, 1.0)
        }

        private fun charDice(a: String, b: String): Double {
            val countA = mutableMapOf<Char, Int>()
            for (c in a) countA[c] = (countA[c] ?: 0) + 1
            var shared = 0
            for (c in b) {
                val left = countA[c] ?: 0
                if (left > 0) {
                    shared++
                    countA[c] = left - 1
                }
            }
            return (2.0 * shared) / (a.length + b.length).toDouble()
        }

        private fun lcsLength(a: String, b: String): Int {
            val prev = IntArray(b.length + 1)
            val curr = IntArray(b.length + 1)
            for (i in 1..a.length) {
                for (j in 1..b.length) {
                    curr[j] = if (a[i - 1] == b[j - 1]) {
                        prev[j - 1] + 1
                    } else {
                        max(prev[j], curr[j - 1])
                    }
                }
                curr.copyInto(prev)
            }
            return prev[b.length]
        }

        private fun levenshtein(a: String, b: String): Int {
            var prev = IntArray(b.length + 1) { it }
            var curr = IntArray(b.length + 1)
            for (i in 1..a.length) {
                curr[0] = i
                for (j in 1..b.length) {
                    val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                    curr[j] = min(
                        min(prev[j] + 1, curr[j - 1] + 1),
                        prev[j - 1] + cost
                    )
                }
                val tmp = prev
                prev = curr
                curr = tmp
            }
            return prev[b.length]
        }

        fun defaultPlaces(): List<PoiPlace> = listOf(
            PoiPlace(
                name = "远大城市广场",
                aliases = listOf("远大广场", "远大商场"),
                address = "常用示例地点（可在常用地点页修改或补充坐标）"
            ),
            PoiPlace(
                name = "公司",
                aliases = listOf("单位", "办公室"),
                address = "待配置公司地址"
            ),
            PoiPlace(
                name = "家",
                aliases = listOf("回家", "小区"),
                address = "待配置家庭地址"
            ),
        )

        fun toJson(places: List<PoiPlace>): String {
            val arr = JSONArray()
            for (p in places) {
                val obj = JSONObject()
                    .put("name", p.name)
                    .put("address", p.address)
                val aliases = JSONArray()
                p.aliases.forEach { aliases.put(it) }
                obj.put("aliases", aliases)
                if (p.hasCoordinates) {
                    obj.put("lat", p.lat)
                    obj.put("lon", p.lon)
                    obj.put("coordinateSystem", p.coordinateSystem.name)
                }
                arr.put(obj)
            }
            return arr.toString(2)
        }

        fun fromJson(json: String): List<PoiPlace> {
            val arr = JSONArray(json)
            val result = mutableListOf<PoiPlace>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val name = obj.optString("name", "").trim()
                if (name.isEmpty()) continue
                val aliasesArr = obj.optJSONArray("aliases")
                val aliases = mutableListOf<String>()
                if (aliasesArr != null) {
                    for (j in 0 until aliasesArr.length()) {
                        val a = aliasesArr.optString(j, "").trim()
                        if (a.isNotEmpty()) aliases.add(a)
                    }
                }
                val lat = obj.optDouble("lat")
                val lon = obj.optDouble("lon")
                val system = CoordinateSystem.entries.find {
                    it.name == obj.optString("coordinateSystem", CoordinateSystem.GCJ02.name)
                }
                val located = system != null && PoiPlace.validCoordinates(lat, lon)
                result.add(
                    PoiPlace(
                        name = name,
                        aliases = aliases,
                        address = obj.optString("address", ""),
                        lat = lat.takeIf { located },
                        lon = lon.takeIf { located },
                        coordinateSystem = if (located) requireNotNull(system) else CoordinateSystem.GCJ02,
                    )
                )
            }
            return result
        }
    }
}

internal fun PoiMatch.navigationParams(query: String) = place.navigationParams(query)

internal fun PoiPlace.navigationParams(query: String): MutableMap<String, Any?> {
    val params = linkedMapOf<String, Any?>(
        "destination" to name,
        "rawQuery" to query,
        "corrected" to (PoiMatcher.normalizeName(query) != PoiMatcher.normalizeName(name)),
    )
    if (hasCoordinates) {
        params["lat"] = lat
        params["lon"] = lon
        params["coordinateSystem"] = coordinateSystem.name
    }
    return params
}
