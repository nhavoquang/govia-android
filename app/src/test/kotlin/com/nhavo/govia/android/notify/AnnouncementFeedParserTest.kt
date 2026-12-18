package com.nhavo.govia.android.notify

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AnnouncementFeedParserTest {

    @Test
    fun parsesSingleObjectAndBilingualFields() {
        val raw = """
            {
              "id": "2026-12-18-v1",
              "channel": "all",
              "title": "Bản đồ 2D HD mới",
              "body": "Sắc nét hơn, có sông hồ và công viên.",
              "title_en": "New 2D HD Map",
              "body_en": "Sharper rendering with rivers and parks.",
              "imageUrl": "https://raw.githubusercontent.com/nhavoquang/assets-store/main/govia-2dhd-update-vi.jpg"
            }
        """.trimIndent()

        val vi = AnnouncementFeedParser.parse(raw, vietnamese = true)
        assertEquals(1, vi.size)
        assertEquals("Bản đồ 2D HD mới", vi[0].title)
        assertEquals("Sắc nét hơn, có sông hồ và công viên.", vi[0].body)
        assertEquals("https://raw.githubusercontent.com/nhavoquang/assets-store/main/govia-2dhd-update-vi.jpg", vi[0].imageUrl)

        val en = AnnouncementFeedParser.parse(raw, vietnamese = false)
        assertEquals("New 2D HD Map", en[0].title)
        assertEquals("Sharper rendering with rivers and parks.", en[0].body)
    }

    @Test
    fun parsesEnvelopeArrayAndFiltersBetaSeenAndVersion() {
        val raw = """
            {
              "announcements": [
                {
                  "id": "beta-1",
                  "channel": "beta",
                  "title": "Beta notice",
                  "body": "For testers only",
                  "imageUrl": "http://insecure.example/img.jpg"
                },
                {
                  "id": "old-only",
                  "channel": "all",
                  "title": "Update now",
                  "body": "Old versions only",
                  "maxVersionCode": 10
                },
                {
                  "id": "all-2",
                  "channel": "all",
                  "title": "Live notice",
                  "body": "For everyone",
                  "minVersionCode": 20
                }
              ]
            }
        """.trimIndent()

        val items = AnnouncementFeedParser.parse(raw, vietnamese = true)
        assertEquals(3, items.size)
        // Non-HTTPS image URL must be ignored
        assertNull(items[0].imageUrl)

        // Release user (includeBeta = false, versionCode = 26) skips beta-1 and old-only, picks all-2
        val forRelease = AnnouncementFeedParser.pickNext(items, seenIds = emptySet(), includeBeta = false, versionCode = 26)
        assertNotNull(forRelease)
        assertEquals("all-2", forRelease.id)

        // Beta user picks beta-1 first
        val forBeta = AnnouncementFeedParser.pickNext(items, seenIds = emptySet(), includeBeta = true, versionCode = 26)
        assertNotNull(forBeta)
        assertEquals("beta-1", forBeta.id)

        // Already seen -> skipped
        val afterSeen = AnnouncementFeedParser.pickNext(items, seenIds = setOf("beta-1", "all-2"), includeBeta = true, versionCode = 26)
        assertNull(afterSeen)
    }
}
