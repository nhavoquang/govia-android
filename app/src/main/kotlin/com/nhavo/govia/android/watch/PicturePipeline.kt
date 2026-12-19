package com.nhavo.govia.android.watch

import com.nhavo.govia.core.model.LatLon
import com.nhavo.govia.core.watchproto.WatchConfig
import com.nhavo.govia.core.watchproto.WatchPicturePacker
import com.nhavo.govia.core.watchproto.WatchPictureLine
import com.nhavo.govia.core.watchproto.WatchPicturePlan
import com.nhavo.govia.core.watchproto.WatchPictureSupport
import com.nhavo.govia.core.watchproto.WatchRoute
import com.nhavo.govia.watch.WatchTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * "2D HD" mode: plans, draws and sends the big map pictures and waits until the watch has each one.
 * Port of the picture part of iOS `NavModel` (sendPictureIfNeeded, drawNextPicture, deliverPicture, pictureReport,
 * pictureFailed). Left out: the picture drawn before "Send" (`EarlyPicture`), which only saves a moment at the start.
 * Everything here runs on the main thread (drawing itself is moved to a background thread by [PictureRenderer]).
 */
class PicturePipeline(
    private val scope: CoroutineScope,
    private val transport: WatchTransport,
    private val renderer: PictureRenderer,
    private val config: () -> WatchConfig,
    private val route: () -> WatchRoute?,
    private val phoneRoute: () -> List<LatLon>,
    private val numbers: () -> Int,
    private val log: (String) -> Unit,
) {
    private var plan: WatchPicturePlan? = null
    private var line: WatchPictureLine? = null
    private var offAt: Pair<LatLon, Double>? = null
    private var job: Job? = null
    private var lastTraveled: Double? = null
    private var lastSpeed = 0.0
    private var session = 0
    private var active = false
    private var first = true
    private var transferS = 2.0
    private var wide = false
    private var ready = false
    // Keep scale=2 (188 KB/image, 3 slots = 564 KB) so GT 5 Pro LiteOS image cache never overflows into black/rainbow
    // corruption and BLE payloads stay ultra-fast (~2-3 KB / 4-5 msgs).
    private var hiRes = false
    private var fineRot = true
    private var sendAt = 0L
    private var lastRdAt = 0L
    private var retryAt = 0L
    private var silentLink = false
    private var inWork = 0
    private class Report(val id: Int, val state: Int, val missing: List<Int>)
    private var report: Report? = null
    private class Sent(val id: Int, val messages: List<String>, val start: Double)
    private val recent = ArrayList<Sent>()

    /** A new route or changed settings: older pictures are no longer valid. */
    fun reset() {
        active = false
        plan = null; line = null; offAt = null
        job?.cancel(); job = null
        recent.clear()
        ready = false
    }

    private class Road(val ahead: List<LatLon>, val line: WatchPictureLine?, val plan: WatchPicturePlan?, val picture: WatchPicturePlan.Picture?, val origin: LatLon?) {
        fun path(center: LatLon): List<Int> {
            if (line == null || plan == null || picture == null || origin == null) return emptyList()
            return line.path(picture, plan, WatchPictureSupport.meters(center, origin))
        }
    }

    private fun roadFor(w: WatchRoute, picture: WatchPicturePlan.Picture?): Road {
        val coords = phoneRoute()
        val p = plan
        if (p == null || picture == null) return Road(coords, null, null, null, null)
        val l = line ?: WatchPictureLine.create(coords.map { WatchPictureSupport.meters(it, w.origin) })?.also { line = it }
        // The whole route stays blue: no grey passed part.
        return Road(coords, l, p, picture, w.origin)
    }

    private fun geometry(wide: Boolean): WatchPicturePlan.Geometry {
        val c = config()
        val (sw, sh) = WatchPictureSupport.screenSize(c.watchShape == WatchConfig.FaceShape.ROUND)
        return WatchPicturePlan.Geometry.of(sw, sh, WatchPictureSupport.visibleHeightM(if (wide) 1 else c.zoom), abs(c.wristOffsetDeg) > 15)
    }

    private fun firstGeometry(wide: Boolean): WatchPicturePlan.Geometry {
        val c = config()
        val (sw, sh) = WatchPictureSupport.screenSize(c.watchShape == WatchConfig.FaceShape.ROUND)
        return WatchPicturePlan.Geometry.first(sw, sh, WatchPictureSupport.visibleHeightM(if (wide) 1 else c.zoom))
    }

    // MARK: Watch messages

    fun onReady(held: Int?, version: Int = 2) {
        ready = true
        if (version >= 4) fineRot = true
        // It has a picture already; the next one follows on its own.
        if (held != null && held > 0) return
        if (job?.isActive == true) {
            // Still being drawn, or just sent, or still being asked about: that one will do. A `rdy` can come late.
            if (inWork != 0 || sendAt == 0L || System.currentTimeMillis() - sendAt < 2_500) return
        }
        active = false   // the next fix starts over
    }

    /** The rider tapped reload on the watch: drop the picture in work and start over (the next one is "fresh"). */
    fun redraw() {
        val now = System.currentTimeMillis()
        if (job?.isActive == true && now - lastRdAt < 2_500) return
        lastRdAt = now
        job?.cancel(); job = null
        ready = true
        active = false
    }

    fun onReport(id: Int, state: Int, missing: List<Int>, version: Int = 2) {
        silentLink = false
        if (version >= 4) fineRot = true
        report = Report(id, state, missing)
        // `deliver` waits for the one in work. Anything else is about a picture it is done with.
        if (id == inWork || state == 1) return
        if (state == 0) {
            val again = pieces(missing, recent.lastOrNull { it.id == id }?.messages ?: emptyList())
            if (again.isNotEmpty()) scope.launch { transport.send(again) }
        } else {
            recent.lastOrNull { it.id == id }?.takeIf { it.start >= 0 }?.let { plan?.drop(it.start) }
        }
    }

    /** Piece 0 is the second message; -1 asks for the first one. */
    private fun pieces(list: List<Int>, messages: List<String>) =
        list.filter { it >= -1 && it + 1 < messages.size }.map { messages[it + 1] }

    // MARK: Sending

    /** Sends a picture and asks the watch about it until it has all of it. [isThere]: it was sent before. */
    private suspend fun deliver(number: Int, messages: List<String>, start: Double, mySession: Int): Boolean {
        fun wanted() = active && mySession == session && job?.isActive == true
        sendAt = System.currentTimeMillis()
        report = null
        inWork = number
        try {
            recent.add(Sent(number, messages, start)); if (recent.size > 5) recent.removeAt(0)
            if (!sendAll(messages)) return false
            // When the watch->phone reverse channel is silent, pause 1.8 s so Flash finishes unpacking cleanly;
            // every 4th strip, probe with 1 `ask` so we recover full ACK + missing-chunk resend as soon as it answers.
            if (silentLink) {
                if (number % 4 == 0) {
                    report = null
                    transport.sendLive("{\"t\":\"ask\",\"id\":$number}")
                    val probeUntil = System.currentTimeMillis() + 2_200
                    while (report?.id != number && System.currentTimeMillis() < probeUntil && wanted()) delay(20)
                    if (!wanted()) return false
                    if (!silentLink) {
                        val pr = report?.takeIf { it.id == number }
                        if (pr?.state == 1) return true
                    } else {
                        return wanted()
                    }
                } else {
                    delay(1_800)
                    return wanted()
                }
            }
            var silent = 0; var again = 0; var lost = 0
            val giveUp = System.currentTimeMillis() + 40_000
            while (wanted() && System.currentTimeMillis() < giveUp) {
                report = null
                transport.sendLive("{\"t\":\"ask\",\"id\":$number}")
                // Watch boxTalk holds `ask` up to 1.0 s + 230 ms tick while unpacking; wait 2.2 s so we never falsely mark it silent.
                val until = System.currentTimeMillis() + 2_200
                while (report?.id != number && System.currentTimeMillis() < until && wanted()) delay(20)
                if (!wanted()) return false
                val r = report?.takeIf { it.id == number }
                if (r == null) {
                    silent++
                    // No word at all after 3 asks (~7 s): switch to paced fallback; periodic probes restore full ACK when it answers.
                    if (silent >= 3) { silentLink = true; log("P$number: watch silent -> safe serial mode"); return true }
                    delay(250); continue
                }
                silent = 0
                when {
                    r.state == 1 -> { if (lost > 0) log("picture P$number: $lost messages sent again"); return true }
                    r.state == -1 -> {
                        again++; lost += messages.size
                        if (again >= 3 || !sendAll(messages)) return false
                    }
                    r.missing.isEmpty() -> delay(200)   // still unpacking
                    else -> {
                        val list = pieces(r.missing, messages)
                        lost += list.size
                        if (list.isEmpty() || !sendAll(list)) return false
                    }
                }
            }
            return false
        } finally { inWork = 0 }
    }

    private suspend fun sendAll(messages: List<String>): Boolean {
        val r = transport.send(messages)
        return r.sent == r.total && r.total > 0
    }

    private fun failed(number: Int, start: Double, mySession: Int, why: String) {
        if (mySession == session) {
            plan?.drop(start)
            offAt = null
            retryAt = System.currentTimeMillis() + 1_000
        }
        log("picture P$number failed: $why")
    }

    // MARK: Planning

    /** Sends the next big picture when the watch needs one. [traveled]: metres along the route, null off route. */
    fun onFix(here: LatLon, traveled: Double?, speed: Double, heading: Double) {
        lastTraveled = traveled
        lastSpeed = speed
        val wRoute = route() ?: return
        if (!active) {
            active = true
            plan = null; offAt = null
            session++
            first = true
            retryAt = 0
            silentLink = false
        }
        if (job?.isActive == true || System.currentTimeMillis() < retryAt) return
        val cfg = config()
        val kmh = speed * 3.6
        val nowWide = cfg.zoom == 0 && kmh > (if (wide) 38 else 46)
        if (nowWide != wide) { wide = nowWide; plan = null }
        val geometry = geometry(wide)
        val center: LatLon
        val pictureHeading: Double
        val side: Double
        val start: Double
        val fresh: Boolean
        val road: Road
        if (traveled != null) {
            if (plan == null) { plan = WatchPictureSupport.plan(wRoute, geometry, cfg.wristOffsetDeg.toDouble(), if (fineRot) 9.0 else 15.0); line = null }
            offAt = null
            val p = plan?.next(traveled, speed, transferS) ?: return
            center = WatchPictureSupport.coordinate(p.center, wRoute.origin)
            pictureHeading = p.headingDeg
            side = p.side
            start = p.start
            fresh = plan?.isFirst ?: true
            road = roadFor(wRoute, p)
        } else {
            // Off the route there is nothing to plan ahead: follow the rider.
            plan = null
            offAt?.let { (at, h) ->
                val d = WatchPictureSupport.meters(here, at).let { Math.hypot(it.x, it.y) }
                if (d < 75 * geometry.metersPerPixel && WatchPicturePlan.difference(h, heading) < 20) return
            }
            offAt = here to heading
            val rawOff = WatchPicturePlan.turned(heading, cfg.wristOffsetDeg.toDouble())
            val step = if (fineRot) 9.0 else 15.0
            pictureHeading = WatchPicturePlan.turned(Math.round(rawOff / step) * step, 0.0)
            center = WatchPictureSupport.moved(here, pictureHeading, geometry.centerAhead * geometry.metersPerPixel)
            side = 0.0
            start = -1.0
            fresh = true
            road = Road(phoneRoute(), null, null, null, null)
        }
        val firstNumber = numbers()
        val mySession = session
        val style = cfg.hdStyle
        val isFirst = first
        val small = firstGeometry(wide)
        // The small one has the rider in the middle.
        val smallCenter = WatchPictureSupport.moved(
            WatchPictureSupport.moved(center, pictureHeading, (small.centerAhead - geometry.centerAhead) * geometry.metersPerPixel),
            pictureHeading + 90, side)
        sendAt = 0
        job = scope.launch { run(firstNumber, mySession, isFirst, geometry, small, center, smallCenter, pictureHeading, start, fresh, road, style, wRoute) }
    }

    private suspend fun run(
        firstNumber: Int, mySession: Int, isFirst: Boolean, geometry: WatchPicturePlan.Geometry, small: WatchPicturePlan.Geometry,
        center: LatLon, smallCenter: LatLon, pictureHeading: Double, start: Double, fresh: Boolean, road: Road,
        style: WatchConfig.HdMapStyle, wRoute: WatchRoute,
    ) {
        fun valid() = mySession == session && active
        var number = firstNumber
        var opening: PictureRenderer.Output? = null
        // The full picture is drawn while the small opening one is drawn, sent and unpacked: street tiles come over the
        // network once for both.
        var preDrawn: Deferred<PictureRenderer.Output?>? = null
        val preScale = if (hiRes) WatchPictureSupport.HI_RES_SCALE else WatchPictureSupport.FULL_SCALE.toDouble()
        if (isFirst) {
            preDrawn = scope.async {
                renderer.render(center, pictureHeading, geometry.metersPerPixel, geometry.width, geometry.height, style, road.ahead, scale = preScale, waitMs = 2_500, partial = true)
            }
            // Better the route alone than a black screen, if the streets do not come.
            opening = renderer.render(smallCenter, pictureHeading, small.metersPerPixel, small.width, small.height, style, road.ahead, scale = preScale, waitMs = 2_500, partial = true)
        }
        if (!valid()) { preDrawn?.cancel(); return }
        // The watch may still be opening its map page. Wait for `rdy` or at most 2.5 s so it never stalls 6 s if `rdy` is lost.
        val waitBegan = System.currentTimeMillis()
        while (!ready && System.currentTimeMillis() - waitBegan < 2_500 && valid()) delay(50)
        if (!valid()) { preDrawn?.cancel(); return }
        ready = true
        if (opening != null) {
            val messages = WatchPicturePacker.messages(number, opening.stream, opening.palette,
                WatchPictureSupport.place(opening.width, opening.height, smallCenter, pictureHeading, small, start, road.path(smallCenter), opening.zCode), fresh)
            val sent = deliver(number, messages, start, mySession)
            if (!valid()) { preDrawn?.cancel(); return }
            if (!sent) { preDrawn?.cancel(); failed(number, start, mySession, "FIRST"); return }
            first = false
            log("first picture P$number ${opening.byteCount} B in ${messages.size} messages, streets ${opening.complete}")
            number = numbers()
        }
        var curCenter = center; var curHeading = pictureHeading; var curStart = start; var curRoad = road
        val nowS = lastTraveled
        if (nowS != null && nowS > start + 25) {
            plan?.next(nowS, lastSpeed, transferS)?.let { newer ->
                curCenter = WatchPictureSupport.coordinate(newer.center, wRoute.origin)
                curHeading = newer.headingDeg
                curStart = newer.start
                curRoad = roadFor(wRoute, newer)
            }
        }
        val drawBegan = System.currentTimeMillis()
        val curScale = if (hiRes) WatchPictureSupport.HI_RES_SCALE else WatchPictureSupport.FULL_SCALE.toDouble()
        val picture = if (preDrawn != null && curStart == start && preScale == curScale) preDrawn.await() else {
            preDrawn?.cancel()
            renderer.render(curCenter, curHeading, geometry.metersPerPixel, geometry.width, geometry.height, style, curRoad.ahead, scale = curScale, waitMs = 2_500, partial = true)
        }
        if (!valid()) return
        if (picture == null) { failed(number, curStart, mySession, "no map data"); return }
        val drawnMs = (System.currentTimeMillis() - drawBegan).toInt()
        var cur = Next(number, WatchPicturePacker.messages(number, picture.stream, picture.palette,
            WatchPictureSupport.place(picture.width, picture.height, curCenter, curHeading, geometry, curStart, curRoad.path(curCenter), picture.zCode),
            fresh && opening == null), curStart, drawnMs)
        var lastDone = System.currentTimeMillis()
        while (true) {
            // Draw the next picture in parallel while sending and confirming the current one. The next one is never sent
            // before the current one is confirmed: sending ahead made the watch drop the picture in flight.
            val drawing = scope.async { drawNext(mySession) }
            val confirmBegan = System.currentTimeMillis()
            val sent = deliver(cur.number, cur.messages, cur.start, mySession)
            val confirmMs = (System.currentTimeMillis() - confirmBegan).toInt()
            if (!valid()) { drawing.cancel(); return }
            if (!sent) {
                drawing.cancel()
                failed(cur.number, cur.start, mySession, "SEND ${confirmMs}ms")
                return
            }
            first = false
            val each = (System.currentTimeMillis() - lastDone) / 1000.0
            lastDone = System.currentTimeMillis()
            transferS = min(15.0, 0.6 * transferS + 0.4 * max(cur.drawnMs / 1000.0, each))
            log("PIC P${cur.number} ${cur.messages.sumOf { it.length }} B/${cur.messages.size} msg, draw ${cur.drawnMs} ms, confirm $confirmMs ms, total ${"%.1f".format(each)} s")
            cur = drawing.await() ?: return
            if (!valid()) return
        }
    }

    private class Next(val number: Int, val messages: List<String>, val start: Double, val drawnMs: Int)

    /** Plans and draws the picture after the one on its way, from where the rider is now. Null when none is needed yet. */
    private suspend fun drawNext(mySession: Int): Next? {
        val traveled = lastTraveled ?: return null
        val wRoute = route() ?: return null
        val pl = plan ?: return null
        val p = pl.next(traveled, lastSpeed, transferS) ?: return null
        val center = WatchPictureSupport.coordinate(p.center, wRoute.origin)
        val geometry = geometry(wide)
        val road = roadFor(wRoute, p)
        val began = System.currentTimeMillis()
        val picture = try {
            val sc = if (hiRes) WatchPictureSupport.HI_RES_SCALE else WatchPictureSupport.FULL_SCALE.toDouble()
            renderer.render(center, p.headingDeg, geometry.metersPerPixel, geometry.width, geometry.height,
                config().hdStyle, road.ahead, scale = sc, waitMs = 2_500, partial = true)
        } catch (e: kotlinx.coroutines.CancellationException) {
            if (mySession == session) plan?.drop(p.start)
            throw e
        }
        if (picture == null || mySession != session || !active) {
            if (mySession == session) plan?.drop(p.start)
            return null
        }
        val number = numbers()
        val messages = WatchPicturePacker.messages(number, picture.stream, picture.palette,
            WatchPictureSupport.place(picture.width, picture.height, center, p.headingDeg, geometry, p.start, road.path(center), picture.zCode), false)
        return Next(number, messages, p.start, (System.currentTimeMillis() - began).toInt())
    }
}
