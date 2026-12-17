package com.nhavo.govia.watch

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WatchEventsTest {
    @Test fun readsEveryKindTheWatchSends() {
        // Exactly what FitNav 1.0.12 sends (index.js / nav.js sendToPhone).
        assertEquals(WatchEvent.Ack(7), WatchEvents.parse("""{"t":"ack","id":7}"""))
        assertEquals(WatchEvent.Started(7), WatchEvents.parse("""{"t":"started","id":7}"""))
        assertEquals(WatchEvent.Arrived(7), WatchEvents.parse("""{"t":"arrived","id":7}"""))
        assertEquals(WatchEvent.Ended(7), WatchEvents.parse("""{"t":"ended","id":7}"""))
        assertEquals(
            WatchEvent.Reroute(7, 10.7769, 106.7009, null),
            WatchEvents.parse("""{"t":"reroute","id":7,"at":[10.7769,106.7009]}"""),
        )
    }

    @Test fun idsAreOptional() {
        assertEquals(WatchEvent.Ack(null), WatchEvents.parse("""{"t":"ack"}"""))
        assertEquals(WatchEvent.Started(null), WatchEvents.parse("""{"t":"started","id":"7"}"""))
        assertEquals(WatchEvent.Ended(null), WatchEvents.parse("""{"t":"ended","id":1.5}"""))
        assertEquals(WatchEvent.Arrived(3), WatchEvents.parse("""{"t":"arrived","id":3.0}"""))
        assertEquals(WatchEvent.Reroute(null, 1.0, 2.0, null), WatchEvents.parse("""{"t":"reroute","at":[1,2]}"""))
    }

    @Test fun rerouteHeadingWhenSent() {
        assertEquals(
            WatchEvent.Reroute(2, 21.0, 105.8, 90.5),
            WatchEvents.parse("""{"t":"reroute","id":2,"at":[21.0,105.8],"h":90.5}"""),
        )
        assertEquals(
            WatchEvent.Reroute(2, 21.0, 105.8, null),
            WatchEvents.parse("""{"t":"reroute","id":2,"at":[21.0,105.8],"h":"x"}"""),
        )
    }

    @Test fun badRerouteIsDropped() {
        assertNull(WatchEvents.parse("""{"t":"reroute","id":2}"""))
        assertNull(WatchEvents.parse("""{"t":"reroute","at":[21.0]}"""))
        assertNull(WatchEvents.parse("""{"t":"reroute","at":[21.0,105.8,3]}"""))
        assertNull(WatchEvents.parse("""{"t":"reroute","at":[91,105.8]}"""))
        assertNull(WatchEvents.parse("""{"t":"reroute","at":[21.0,181]}"""))
        assertNull(WatchEvents.parse("""{"t":"reroute","at":["21","105"]}"""))
        assertNull(WatchEvents.parse("""{"t":"reroute","at":[true,false]}"""))
    }

    @Test fun junkIsIgnored() {
        assertNull(WatchEvents.parse(""))
        assertNull(WatchEvents.parse("""{"t":"ack","id":7"""))
        assertNull(WatchEvents.parse("""[1,2]"""))
        assertNull(WatchEvents.parse("""{"id":7}"""))
        assertNull(WatchEvents.parse("""{"t":7}"""))
        assertNull(WatchEvents.parse("""{"t":"hello","id":7}"""))
        assertEquals(WatchEvent.Look(7, 120.0, -45.0), WatchEvents.parse("""{"t":"look","id":7,"c":[120,-45]}"""))
        assertEquals(WatchEvent.Look(7, null, null), WatchEvents.parse("""{"t":"look","id":7}"""))
        assertNull(WatchEvents.parse("""{"t":"look","id":7,"c":[1]}"""))
        assertNull(WatchEvents.parse("""{"t":"look","id":7,"c":["a",2]}"""))
    }

    @Test fun pictureMessages() {
        assertEquals(WatchEvent.PictureReady(3, 12), WatchEvents.parse("""{"t":"rdy","id":3,"p":12}"""))
        assertEquals(WatchEvent.PictureReady(null, null), WatchEvents.parse("""{"t":"rdy"}"""))
        assertEquals(WatchEvent.Redraw(7), WatchEvents.parse("""{"t":"rd","id":7}"""))
        assertEquals(WatchEvent.PictureReport(5, 1, emptyList()), WatchEvents.parse("""{"t":"pok","id":5,"e":0}"""))
        assertEquals(WatchEvent.PictureReport(5, -1, emptyList()), WatchEvents.parse("""{"t":"pok","id":5,"e":2}"""))
        assertEquals(WatchEvent.PictureReport(5, 0, listOf(-1, 4)), WatchEvents.parse("""{"t":"pre","id":5,"m":[-1,4]}"""))
        assertEquals(WatchEvent.PictureReport(5, 1, emptyList()), WatchEvents.parse("""{"t":"st","id":5,"e":1,"k":"1,2,3,4,5,6"}"""))
        assertNull(WatchEvents.parse("""{"t":"pre","m":[1]}"""))
    }
}
