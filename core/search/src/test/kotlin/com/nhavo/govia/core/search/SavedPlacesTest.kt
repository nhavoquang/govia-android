package com.nhavo.govia.core.search

import com.nhavo.govia.core.model.Place
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SavedPlacesTest {
    @Test fun presetReplacesAndGoesFirst() {
        var s = SavedPlaces().setPreset(SavedPlace.Kind.HOME, "", "Nhà", "", 21.0, 105.0)
        s = s.toggleFavorite("Cafe", "Đã lưu", "x", 21.1, 105.1)
        s = s.setPreset(SavedPlace.Kind.HOME, "Nhà mới", "Nhà", "", 21.2, 105.2)
        assertEquals(2, s.items.size)
        assertEquals("Nhà mới", s.home!!.name)
        assertEquals(SavedPlace.Kind.HOME, s.items[0].kind)
        assertEquals("Công ty", SavedPlaces().setPreset(SavedPlace.Kind.WORK, "", "Công ty", "", 1.0, 1.0).work!!.name)
    }

    @Test fun toggleWithin60mRemoves() {
        var s = SavedPlaces().toggleFavorite("A", "Đã lưu", "", 21.0, 105.0)
        assertTrue(s.isSavedFavorite(21.0002, 105.0))        // ~22 m
        s = s.toggleFavorite("A", "Đã lưu", "", 21.0002, 105.0)
        assertTrue(s.favorites.isEmpty())
        s = s.toggleFavorite("", "Địa điểm đã lưu", "", 21.0, 105.0)
        assertEquals("Địa điểm đã lưu", s.favorites[0].name)
        assertTrue(!s.isSavedFavorite(21.001, 105.0))        // ~111 m
    }

    @Test fun jsonRoundTripAndBadInput() {
        val s = SavedPlaces().setPreset(SavedPlace.Kind.HOME, "Nhà", "Nhà", "Hà Nội", 21.0, 105.0).toggleFavorite("Quán \"A\"", "", "", 21.1, 105.1)
        assertEquals(s, SavedPlaces.fromJson(s.toJson()))
        assertEquals(SavedPlaces(), SavedPlaces.fromJson("not json"))
        assertEquals(SavedPlaces(), SavedPlaces.fromJson(null))
        assertEquals(1, SavedPlaces.fromJson("""[{"kind":"home","name":"x","latitude":1,"longitude":2},{"kind":"zzz"}]""").items.size)
    }

    @Test fun toPlaceLabels() {
        val h = SavedPlaces().setPreset(SavedPlace.Kind.HOME, "12 Hàng Bạc", "Nhà", "Hà Nội", 21.0, 105.0).home!!
        assertEquals("Nhà · 12 Hàng Bạc", h.toPlace("Nhà", "Công ty").name)
    }

    @Test fun recentsDedupeAndCap() {
        var r = RecentPlaces()
        r = r.add(Place("A", "", 21.0, 105.0)).add(Place("B", "", 21.1, 105.1)).add(Place("A", "x", 21.0001, 105.0001))
        assertEquals(listOf("A", "B"), r.items.map { it.name })
        for (i in 0 until 15) r = r.add(Place("P$i", "", 20.0 + i, 105.0))
        assertEquals(RecentPlaces.LIMIT, r.items.size)
        assertEquals("P14", r.items[0].name)
        assertEquals(r, RecentPlaces.fromJson(r.toJson()))
    }
}
