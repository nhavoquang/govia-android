package com.nhavo.govia.watch.wear

import com.nhavo.govia.watch.LinkState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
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
    var authorizeDelayMs = 0L
    /** Fingerprints passed to registerReceiver, in order; like the SDK adapter, the latest replaces the earlier one. */
    val registrations = mutableListOf<String>()
    var activeReceiverFp: String? = null
    var sendInFlight = false
    var registeredDuringSend = false
    override suspend fun isAuthorized() = authorized
    var authorizeCalls = 0
    var names = listOf("Fit 4")
    var preferred: String? = null
    override fun watchNames() = names
    override fun setPreferredWatch(name: String?) { preferred = name }
    override suspend fun authorize(): Pair<Boolean, Int> {
        authorizeCalls++
        delay(authorizeDelayMs) // user reading Huawei Health's consent page
        authorized = true
        return true to 0
    }
    override suspend fun findWatch() = (if (watch == null) null else preferred?.takeIf { it in names } ?: watch) to 0
    override suspend fun pingWatchApp() = if (pingCodes.size > 1) pingCodes.removeFirst() else pingCodes.first()
    override suspend fun send(text: String, watchFingerprint: String): Int {
        sendInFlight = true
        delay(5)
        val c = failOn(count++, text, watchFingerprint)
        if (c == 0) sent += text
        sendInFlight = false
        return c
    }
    override suspend fun registerReceiver(watchFingerprint: String, onMessage: (String) -> Unit): Int {
        if (sendInFlight) registeredDuringSend = true
        registrations += watchFingerprint
        activeReceiverFp = watchFingerprint
        return 0
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class WearEngineTransportTest {
    private val cfg = WearConfig(watchFingerprint = "A".repeat(64))
    private val pointCfg = WearConfig(watchFingerprint = "04" + "ab".repeat(64)) // raw EC point, 130 hex digits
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

    @Test fun pictureAskIsNotDroppedWhileLinkIsBusy() = runTest {
        val b = FakeBridge()
        val t = make(b)
        assertEquals(LinkState.Connected, t.connect())
        val big = launch { t.send(List(5) { """{"t":"pc","i":$it}""" }) }
        delay(1)   // the picture holds the link
        assertTrue(t.sendLive("""{"t":"pos","seq":1}"""))
        assertTrue(t.sendLive("""{"t":"ask","id":7}"""))
        big.join(); advanceUntilIdle()
        assertTrue(b.sent.contains("""{"t":"ask","id":7}"""))
        assertTrue(b.sent.contains("""{"t":"pos","seq":1}"""))
        // The question goes before the position.
        assertTrue(b.sent.indexOf("""{"t":"ask","id":7}""") < b.sent.indexOf("""{"t":"pos","seq":1}"""))
    }

    @Test fun slowAuthorizeStillConnects() = runTest {
        val b = FakeBridge().apply { authorized = false; authorizeDelayMs = 30_000 }
        val t = make(b)
        assertEquals(LinkState.Connected, t.connect())
        assertTrue(b.authorized)
    }

    @Test fun authorizeGivesUpAfterItsOwnLimit() = runTest {
        val b = FakeBridge().apply { authorized = false; authorizeDelayMs = 200_000 }
        assertEquals(WearStatus.TIMEOUT, (make(b).connect() as LinkState.Error).code)
    }

    @Test fun receiverMovesToWorkingFingerprintVariant() = runTest {
        val variants = pointCfg.fingerprintVariants
        assertTrue(variants.size > 1)
        val good = variants[1]
        val b = FakeBridge().apply { failOn = { _, _, fp -> if (fp == good) 0 else 206 } }
        val t = WearEngineTransport(b, pointCfg, this, pacingMs = 0, pingStepMs = 10, pingWindowMs = 30)
        val r = t.send(listOf("a", "b", """{"t":"end","id":1}"""))
        assertTrue(r.routeDelivered); assertEquals(3, r.sent)
        advanceUntilIdle()
        assertEquals(listOf(variants.first(), good), b.registrations) // registered again once, not per message
        assertEquals(good, b.activeReceiverFp)
        assertFalse(b.registeredDuringSend)
        t.send(listOf("""{"t":"end","id":2}"""))
        advanceUntilIdle()
        assertEquals(2, b.registrations.size)
    }

    @Test fun backgroundCheckNeverOpensHealth() = runTest {
        val b = FakeBridge().apply { authorized = false }
        val t = make(b)
        t.checkQuietly()
        assertEquals(LinkState.NeedAuth, t.state.value)
        assertEquals(0, b.authorizeCalls)
    }

    @Test fun backgroundCheckConnectsWhenAllowed() = runTest {
        val b = FakeBridge()
        val t = make(b)
        t.checkQuietly()
        assertEquals(LinkState.Connected, t.state.value)
        assertEquals("Fit 4", t.watchName.value)
        assertEquals(1, b.registrations.size)
        t.checkQuietly() // connected: no second receiver
        assertEquals(1, b.registrations.size)
    }

    @Test fun backgroundCheckSeesNoWatch() = runTest {
        val b = FakeBridge().apply { watch = null }
        val t = make(b)
        t.checkQuietly()
        assertEquals(LinkState.NoDevice, t.state.value)
    }

    @Test fun picksAnotherPairedWatch() = runTest {
        val b = FakeBridge().apply { names = listOf("HUAWEI WATCH FIT 4", "HUAWEI WATCH GT 5 Pro"); watch = names[0] }
        val t = make(b)
        t.checkQuietly()
        assertEquals(b.names, t.watches.value)
        assertEquals("HUAWEI WATCH FIT 4", t.watchName.value)
        t.selectWatch("HUAWEI WATCH GT 5 Pro")
        advanceUntilIdle()
        assertEquals("HUAWEI WATCH GT 5 Pro", b.preferred)
        assertEquals("HUAWEI WATCH GT 5 Pro", t.watchName.value)
        assertEquals(LinkState.Connected, t.state.value)
        assertEquals(2, b.registrations.size) // receiver registered again for the new watch
    }

    @Test fun startConnectAsksForPermissionOnce() = runTest {
        val b = FakeBridge().apply { authorized = false; authorizeDelayMs = 5_000 }
        val t = make(b)
        t.startConnect()
        t.startConnect() // second tap while the consent page is open
        advanceUntilIdle()
        assertEquals(1, b.authorizeCalls)
        assertEquals(LinkState.Connected, t.state.value)
        assertFalse(t.busy.value)
    }

    @Test fun waitsUntilWatchListensToThisPhone() = runTest {
        // The watch app answers this phone only after it turned to it (here after 6 s); before that every send says 206.
        val b = FakeBridge()
        b.failOn = { _, _, _ -> if (testScheduler.currentTime < 6_000) 206 else 0 }
        val t = make(b)
        val r = t.send(listOf("""{"t":"cfg"}""", """{"t":"end","id":1}"""))
        assertTrue(r.routeDelivered); assertEquals(2, r.sent)
        assertEquals(LinkState.Connected, t.state.value)
    }

    @Test fun givesUpWhenWatchNeverListens() = runTest {
        val b = FakeBridge().apply { failOn = { _, _, _ -> 206 } }
        val t = make(b)
        val r = t.send(listOf("""{"t":"cfg"}""", """{"t":"end","id":1}"""))
        assertFalse(r.routeDelivered)
        assertTrue(testScheduler.currentTime >= 20_000)
        assertEquals(206, (t.state.value as LinkState.Error).code)
    }
}
