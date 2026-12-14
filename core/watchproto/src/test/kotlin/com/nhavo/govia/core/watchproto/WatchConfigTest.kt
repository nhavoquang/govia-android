package com.nhavo.govia.core.watchproto

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Expected strings follow govia-ios WatchSettings.swift `message` (iOS 1.0.4); not yet compared with real Swift output. */
class WatchConfigTest {
    @Test fun defaultCfgMatchesIosDefaults() {
        val expected = "{\"t\":\"cfg\",\"as\":1,\"vb\":1,\"ks\":1,\"zm\":0,\"th\":\"light\",\"lg\":\"vi\",\"ck\":1," +
            "\"cr\":[775,46],\"cc\":[700,200],\"wo\":0,\"m\":0,\"g25\":0,\"dt\":0,\"smR\":160,\"ml\":3,\"sb\":0,\"sa\":0,\"sz\":0," +
            "\"hud\":[160,420,170,750,850,220,850,400],\"sv\":\"1,1,0,vi,1,1,1;775;46;700;200,0,0,160;420;170;750;850;220;850;400,0\"}"
        assertEquals(expected, WatchConfig().message("vi"))
    }

    @Test fun cockpitAndRoundText() {
        val c = WatchConfig(viewMode = WatchConfig.ViewMode.COCKPIT_25D, theme = "dark", vecDt = 2, zoom = 1)
        assertTrue(c.message("en").contains("\"g25\":1,\"dt\":280"))
        assertTrue(c.message("en").contains("\"sv\":\"1,1,1,en,1,0,"))
        val round = WatchConfig(connectedShape = WatchConfig.FaceShape.ROUND, viewMode = WatchConfig.ViewMode.VECTOR_2D)
        assertTrue(round.textOnly)
        assertEquals(2, round.modeOnWatch)
        assertEquals(0, WatchConfig(viewMode = WatchConfig.ViewMode.TEXT_ONLY).modeOnWatch)
        assertTrue(WatchConfig.ViewMode.VECTOR_2D !in round.availableModes)
        assertTrue(WatchConfig.ViewMode.BIG_PICTURE !in WatchConfig().availableModes) // until pictures are sent
    }

    @Test fun shapeFromWatchName() {
        val r = WatchConfig.FaceShape.RECTANGLE
        val o = WatchConfig.FaceShape.ROUND
        assertEquals(r, WatchConfig.FaceShape.ofWatchNamed("HUAWEI WATCH FIT 4-1A2"))
        assertEquals(o, WatchConfig.FaceShape.ofWatchNamed("HUAWEI WATCH GT 5-1A2"))
        assertEquals(o, WatchConfig.FaceShape.ofWatchNamed("HUAWEI WATCH 4"))
        assertEquals(null, WatchConfig.FaceShape.ofWatchNamed("Something"))
    }

    @Test fun platformSuffixStillWorks() {
        val m = WatchConfig.withPlatform(WatchConfig().message("vi"))
        assertTrue(m.endsWith(",\"pf\":\"android\",\"pv\":2}"))
    }
}
