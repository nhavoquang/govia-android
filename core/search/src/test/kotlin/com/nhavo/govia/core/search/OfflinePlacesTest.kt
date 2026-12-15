package com.nhavo.govia.core.search

import com.nhavo.govia.core.model.Place
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OfflinePlacesTest {
    @Test fun foldRemovesAccentsAndPunctuation() {
        assertEquals("bach hoa xanh da nang", OfflinePlaces.fold("Bách Hóa Xanh - Đà Nẵng"))
        assertEquals("sieu thi 210 pham van dong", OfflinePlaces.fold("Sieu Thi, 210  Phạm Văn Đồng!"))
        assertEquals("", OfflinePlaces.fold("  ...  "))
    }

    @Test fun termsLeaveTheLastWordOpen() {
        assertEquals("\"bach\" \"hoa\" \"xa\"*", OfflinePlaces.terms("bách hóa xa"))
        assertEquals("\"cafe\"*", OfflinePlaces.terms("Café"))
        assertNull(OfflinePlaces.terms("a"))
        assertNull(OfflinePlaces.terms("  "))
    }

    @Test fun matchesTryNameFirst() {
        assertEquals(listOf("{n} : (\"a\"*)", "\"a\"*"), OfflinePlaces.matches("\"a\"*"))
    }

    @Test fun mergeDropsSameNameWithin150m() {
        val a = Place("Bách Hóa Xanh", "x", 16.0, 107.0)
        val sameClose = Place("bach hoa xanh", "y", 16.0005, 107.0)   // ~55 m
        val sameFar = Place("Bách Hóa Xanh", "z", 16.01, 107.0)       // ~1.1 km
        val other = Place("Cà phê", "w", 16.0, 107.0)
        val out = OfflinePlaces.merge(listOf(listOf(a), listOf(sameClose, sameFar, other)))
        assertEquals(listOf(a, sameFar, other), out)
    }

    @Test fun mergeStopsAtLimit() {
        val many = (1..20).map { Place("P$it", "", 16.0 + it, 107.0) }
        assertEquals(10, OfflinePlaces.merge(listOf(many)).size)
    }
}
