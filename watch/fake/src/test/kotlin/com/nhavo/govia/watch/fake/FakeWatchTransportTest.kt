package com.nhavo.govia.watch.fake

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FakeWatchTransportTest {
    @Test fun recordsSentMessages() = runTest {
        val t = FakeWatchTransport()
        val r = t.send(listOf("""{"t":"start"}""", """{"t":"end","id":1}"""))
        assertEquals(2, t.sent.size)
        assertTrue(r.routeDelivered)
    }
}
