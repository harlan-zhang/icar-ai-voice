package com.icar03.localvoice

import com.icar03.localvoice.model.CoordinateSystem
import com.icar03.localvoice.model.PoiPlace
import com.icar03.localvoice.model.ShortcutActionOption
import com.icar03.localvoice.model.ShortcutManager
import com.icar03.localvoice.model.VehicleCapabilities
import com.icar03.localvoice.model.VoiceAction
import com.icar03.localvoice.nlu.PoiMatcher
import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorTests {
    @Test fun addressSuggestionThresholdCountsLettersAndDigitsInsteadOfPunctuation() {
        listOf("", "家", "万， ", "#!?", "号".repeat(121)).forEach { assertFalse(canSuggestAddress(it)) }
        listOf("万达", "7号", "A B", "东莞市南城街道").forEach { assertTrue(canSuggestAddress(it)) }
    }

    @Test fun whitespaceAndSemicolonsWorkWithoutAcceptingExtraFields() {
        listOf(",", "，", ";", "；", " ", "  ", "\t").forEach {
            assertEquals(31.2304 to 121.4737, parseCoordinates(" 31.2304 $it 121.4737 "))
        }
        listOf("31,,120", ";31,120", "31 120;", "31 120 1", "31; ;120").forEach {
            assertNull(it, parseCoordinates(it))
        }
    }

    @Test fun swappedHintRequiresUnambiguousValidLongitudeFirst() {
        assertEquals(31.2304 to 121.4737, detectSwappedCoordinates("121.4737, 31.2304"))
        assertEquals(-90.0 to -180.0, detectSwappedCoordinates("-180；-90"))
        listOf("90 31", "31;121", "181 31", "120 91", "120", "NaN,31", "120,31,2").forEach {
            assertNull(it, detectSwappedCoordinates(it))
        }
    }

    @Test fun editorAddressCanBeReplacedOrClearedIndependentlyOfDatum() {
        val gps = PoiPlace("家", address = "旧地址", lat = 31.0, lon = 120.0, coordinateSystem = CoordinateSystem.WGS84)
        assertEquals(gps.copy(address = ""), gps.withEditorLocation("31 120", ""))
        assertEquals(PoiPlace("家", address = "新地址", lat = 30.0, lon = 110.0), gps.withEditorLocation("30,110", "新地址"))
        assertEquals(PoiPlace("家", address = "备注"), gps.withEditorLocation("", "备注"))
    }

    @Test fun normalizedNameCheckExcludesOnlyEditedIndex() {
        val places = listOf(PoiPlace("AB 大厦"), PoiPlace("AB 大厦东门"))
        assertEquals(0, PoiMatcher.indexOfName(places, "a-b（大厦）"))
        assertEquals(-1, PoiMatcher.indexOfName(places, "AB大厦", excluding = 0))
        assertEquals(1, PoiMatcher.indexOfName(places, "AB大厦 东门", excluding = 0))
        assertEquals(2, PoiMatcher.indexOfName(places + places[0], "AB大厦", excluding = 0))
    }

    @Test fun staleIndexCannotEditOrDeleteAnIdenticalReplacement() {
        val first = PoiPlace("公司")
        val second = first.copy()
        val entry = IndexedValue(1, second)
        assertTrue(entry.isCurrentIn(listOf(first, second)))
        assertFalse(entry.isCurrentIn(listOf(second, first)))
        assertFalse(entry.isCurrentIn(listOf(second)))
    }

    @Test fun suggestionsAreShortAndAliasesDeduplicateBySpokenName() {
        assertEquals(listOf("回家", "家里"), aliasSuggestions("家"))
        assertEquals(listOf("单位", "办公室"), aliasSuggestions("公 司"))
        assertTrue("远大广场" in aliasSuggestions("远大城市广场"))
        assertEquals(listOf("莲花山"), aliasSuggestions("莲花山公园"))
        assertEquals(listOf("虹桥站"), aliasSuggestions("虹桥火车站"))
        assertTrue(aliasSuggestions("医院").isEmpty())
        val aliases = listOf("公 司", "办公室", "办公 室", "AB", "a-b", "！")
        assertEquals(listOf("办公室", "AB"), PoiMatcher.cleanAliases("公司", aliases))
    }

    @Test fun coordinatesAcceptLocalSeparatorsAndBoundaryValues() {
        assertEquals(31.2304 to 121.4737, parseCoordinates(" 31.2304， 121.4737 "))
        assertEquals(-90.0 to 180.0, parseCoordinates("-90,180"))
        assertEquals(0.0 to 0.0, parseCoordinates("0,0"))
    }

    @Test fun invalidCoordinatesAreNotSavedAsAPartialLocation() {
        listOf("", "30", ",120", "1,2,3", "91,1", "-91,1", "1,181", "1,-181", "NaN,2", "0,Infinity")
            .forEach { assertNull(it, parseCoordinates(it)) }
    }

    @Test fun editorDoesNotDuplicateTemperatureAfterAndroidJsonRoundTrip() {
        val stored = VoiceAction("hvac_temp", mapOf("tempC" to 26, "zone" to "all"))
        val options = ShortcutActionOption.availableToAdd(listOf(stored), VehicleCapabilities())
        assertEquals("空调制暖 · 26℃", ShortcutActionOption.describeAction(stored))
        assertFalse(options.any { it.params["tempC"] == 26.0 })
        assertTrue(options.any { it.params["tempC"] == 24.0 })
    }

    @Test fun editorKeepsExistingSelectionSeparateAndFiltersMissingHardware() {
        val existing = listOf(VoiceAction("wiper_front", mapOf("mode" to "auto")))
        val base = ShortcutActionOption.availableToAdd(existing, VehicleCapabilities())
        assertFalse(base.contains(existing.first()))
        assertFalse(base.any { it.type in setOf("seat_heat", "sunroof", "tailgate") })
        assertTrue(base.any { it.type == "wiper_rear" })
        val equipped = ShortcutActionOption.availableToAdd(existing, VehicleCapabilities(sunroof = true))
        assertTrue(equipped.any { it.type == "sunroof" })
    }

    @Test fun deletingLastItemPersistsAsEmptyLists() {
        val scenes = ShortcutManager()
        scenes.setAll(ShortcutManager.fromJson(ShortcutManager.toJson(emptyList())))
        val places = PoiMatcher()
        places.setPlaces(PoiMatcher.fromJson(PoiMatcher.toJson(emptyList())))
        assertTrue(scenes.getAll().isEmpty())
        assertTrue(places.getPlaces().isEmpty())
    }

    @Test(expected = JSONException::class)
    fun corruptShortcutFileIsDifferentFromEmptyList() {
        ShortcutManager.fromJson("[{")
    }
}
