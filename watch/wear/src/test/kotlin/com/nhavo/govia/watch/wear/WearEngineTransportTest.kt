package com.nhavo.govia.watch.wear

import com.nhavo.govia.watch.LinkState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private class FakeBridge : WearBridge {
    override var sdkAvailable = true
    var authorized = true
    var watch: String? = "Fit 4"
    var pingCodes = ArrayDeque(listOf(0))
    val sent = mutableListOf<String>()
    var failOn: (Int, String, String) -> Int = { _, _, _ -> 0 }
    var count = 0
    override suspend fun isAuthorized() = authorized
    override suspend fun authorize() = authorized to 0
    override suspend fun findWatch() = watch to (if (watch == null) 0 else 0)
    override suspend fun pingWatchApp() = if (pingCodes.size > 1) pingCodes.removeFirst() else pingCodes.first()
    override suspend fun send(text: String, watchFingerprint: String): Int {
        val c = failOn(count++, text, watchFingerprint)
        if (c == 0) sent += text
        return c
    }
    override suspend fun registerReceiver(watchFingerprint: String, onMessage: (String) -> Unit) = 0
}

@OptIn(ExperimentalCoroutinesApi::class)
class WearEngineTransportTest {
    private val cfg = WearConfig(watchFingerprint = "A".repeat(64))
    private fun TestScope.make(b: FakeBridge) = WearEngineTransport(b, cfg, this, pacingMs = 0, pingStepMs = 10, pingWindowMs = 30)

    @Test fun connectsAndSendsRoute() = runTest {
        val b = FakeBridge()
        val t = make(b)
        val r = t.send(listOf("""{"t":"start"}""", """{"t":"end","id":1}""", """{"t":"x"}"""))
        assertEquals(LinkState.Connected, t.state.value)
        assertTrue(r.routeDelivered); assertEquals(3, r.sent)
    }

    @Test fun noWatchMeansNoDevice() = runTest {
        val b = FakeBridge().apply { watch = null }
        val t = make(b)
        assertFalse(t.send(listOf("a")).routeDelivered)
        assertEquals(LinkState.NoDevice, t.state.value)
    }

    @Test fun extrasFailureDoesNotFailRoute() = runTest {
        val b = FakeBridge().apply { failOn = { _, text, _ -> if (text.contains("\"x\"")) 218 else 0 } }
        val t = make(b)
        val r = t.send(listOf("""{"t":"end","id":1}""", """{"t":"x"}"""))
        assertTrue(r.routeDelivered); assertEquals(1, r.extrasFailed)
    }

    @Test fun coreFailureStops() = runTest {
        val b = FakeBridge().apply { failOn = { _, text, _ -> if (text == "bad") 218 else 0 } }
        val t = make(b)
        val r = t.send(listOf("ok", "bad", """{"t":"end","id":1}"""))
        assertFalse(r.routeDelivered); assertEquals(1, r.sent)
        assertTrue(t.state.value is LinkState.Error)
    }

    @Test fun fingerprintVariantRetry() = runTest {
        val variants = cfg.fingerprintVariants
        val good = variants.last()
        val b = FakeBridge().apply { failOn = { _, _, fp -> if (fp == good) 0 else 206 } }
        val t = make(b)
        val r = t.send(listOf("""{"t":"end","id":1}"""))
        assertTrue(r.routeDelivered)
    }

    @Test fun pingWaitsWhileWatchAppOpens() = runTest {
        val b = FakeBridge().apply { pingCodes = ArrayDeque(listOf(201, 201, 0)) }
        val t = make(b)
        assertEquals(LinkState.Connected, t.connect())
    }

    @Test fun noSdkIsError() = runTest {
        val b = FakeBridge().apply { sdkAvailable = false }
        assertTrue(make(b).connect() is LinkState.Error)
    }

    @Test fun emptyFingerprintIsConfigError() = runTest {
        val t = WearEngineTransport(FakeBridge(), WearConfig(""), this)
        assertTrue(t.connect() is LinkState.Error)
    }

    @Test fun liveDroppedWhenNotConnected() = runTest {
        assertFalse(make(FakeBridge()).sendLive("""{"t":"pos"}"""))
    }
}
