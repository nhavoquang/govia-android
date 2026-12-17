package com.nhavo.govia.core.search

import java.net.URI
import java.net.URLDecoder

/**
 * Turns what Google Maps (or Apple Maps) shares into a destination (port of iOS `SharedLink`).
 *
 * Google Maps shares text such as "Hồ Hoàn Kiếm\nHàng Trống, Hoàn Kiếm, Hà Nội\nhttps://maps.app.goo.gl/AbCd".
 * The short link redirects to a long URL that usually carries coordinates:
 *   .../maps/place/Name/@21.02,105.85,17z/data=...!3d21.0287!4d105.8522
 *   .../maps?q=21.0287,105.8522
 * No Google API is called; the link is only followed to read its address.
 */
object SharedLink {
    sealed interface Result {
        data class Place(val name: String, val point: GeoPoint) : Result

        /** No coordinates in the link: try these queries in order, preferring hits near [near]. */
        data class Search(val queries: List<String>, val near: GeoPoint?) : Result

        /** A short Plus Code ("W3FH+5R Gio Linh, Quang Tri"): needs a nearby point, found from [locality] or where you are. */
        data class ShortPlusCode(val code: String, val locality: String?, val name: String) : Result
    }

    data class Parsed(
        val place: GeoPoint? = null,
        val viewport: GeoPoint? = null,
        val name: String? = null,
        val query: String? = null,
    )

    /** The short link only redirects for a phone browser (a desktop one gets a page that redirects by script). */
    private const val MOBILE_UA =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1"

    /** The desktop Google Maps page is the one known to carry the place-data link (see [placeAnswer]). */
    private const val DESKTOP_UA =
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val pinRe = Regex("""!3d(-?\d+\.\d+)!4d(-?\d+\.\d+)""")
    private val viewportRe = Regex("""@(-?\d+\.\d+),(-?\d+\.\d+)""")
    private val centerRe = Regex("""center=(-?\d+\.\d+),(-?\d+\.\d+)(?:&amp;|&)zoom=(\d+)""")
    private val placeDataRe = Regex("""\[null,null,(-?\d{1,2}\.\d+),(-?\d{1,3}\.\d+)]""")
    private val fullPlusRe = Regex(""""([23456789CFGHJMPQRV][23456789CFGHJMPQRVWX]{7}\+[23456789CFGHJMPQRVWX]{2,7})[" ]""")
    private val previewLinkRe = Regex("""<link href="(/maps/preview/place\?[^"]+)"""")
    private val placeNameRe = Regex("""/place/([^/@?]+)""")
    private val pairRe = Regex("""^\s*(-?\d{1,2}\.\d+)\s*[,;\s]\s*(-?\d{1,3}\.\d+)\s*$""")
    private val urlRe = Regex("""https?://[^\s<>"]+""")
    private val metaNameRe = Regex("""<meta content="([^"]+)" itemprop="name""" + "\"")
    private val ogTitleRe = Regex("""property="og:title" content="([^"]+)"""")

    /** Steps of the last link resolution (status codes, hosts), shown in the app's log to find out why a link failed. */
    @Volatile var lastTrace: List<String> = emptyList()
        private set
    private val trace = java.util.Collections.synchronizedList(mutableListOf<String>())
    private fun note(step: String) { trace.add(step) }

    /** Google's id of a place: "ftid=0x...:0x..." or "!1s0x...:0x..." in a link. */
    private val ftidRe = Regex("""(?:ftid=|!1s)(0x[0-9a-fA-F]+(?::|%3A)0x[0-9a-fA-F]+)""")

    /** True when the text looks like a shared map link, plain coordinates or a Plus Code. */
    fun looksShared(text: String): Boolean =
        firstUrl(text) != null || coordinatePair(text) != null || PlusCode.find(text) != null

    suspend fun resolve(text: String, http: HttpFetcher, sharedPlaceLabel: String = "Điểm đã chia sẻ"): Result? {
        val lines = text.split(Regex("\r\n|\r|\n")).map { it.trim() }.filter { it.isNotEmpty() }
        val textLines = lines.filter { !it.lowercase().contains("http") }
        val sharedName = textLines.firstOrNull() ?: ""

        val url = firstUrl(text)
        coordinatePair(text)?.let { pair -> if (url == null) return Result.Place(sharedPlaceLabel, pair) }
        // A Plus Code in the text is the exact spot: no need to search by name.
        val plus = PlusCode.find(textLines.joinToString("\n"))
        fun plusResult(name: String): Result? {
            if (plus == null) return null
            if (plus.isFull) PlusCode.decode(plus.code)?.let { return Result.Place(name, it) }
            return Result.ShortPlusCode(plus.code, plus.locality, name)
        }
        if (url == null && plus != null) {
            val name = textLines.firstOrNull { PlusCode.find(it) == null } ?: textLines.firstOrNull() ?: sharedPlaceLabel
            return plusResult(name)
        }
        if (url == null) {
            return if (textLines.isEmpty()) null else Result.Search(queries(sharedName, textLines, null), null)
        }

        trace.clear()
        val fetched = try { follow(url, http) } finally { lastTrace = trace.toList() }
        val candidates = listOf(url) + fetched.urls
        var name = sharedName
        var viewport: GeoPoint? = null
        var placeViewport: GeoPoint? = null
        var query: String? = null
        var pinned: GeoPoint? = null
        for (candidate in candidates.reversed()) {
            val parsed = parse(candidate)
            if (name.isEmpty() && parsed.name != null) name = parsed.name
            if (pinned == null) pinned = parsed.place
            if (viewport == null) viewport = parsed.viewport
            // A /maps/place/ link is centred on the place itself.
            if (placeViewport == null && parsed.name != null) placeViewport = parsed.viewport
            if (query == null) query = parsed.query
        }

        // Google sometimes answers with a page instead of a redirect: read coordinates from it.
        if (pinned == null && placeViewport == null && fetched.body != null) {
            val page = parseBody(fetched.body)
            pinned = page.place
            if (viewport == null) viewport = page.viewport
            if (name.isEmpty() && page.name != null) name = page.name
        }

        val label = name.ifEmpty { sharedPlaceLabel }
        if (pinned != null) return Result.Place(label, pinned)
        if (placeViewport != null) return Result.Place(label, placeViewport)
        plusResult(label)?.let { return it }

        val list = queries(name, textLines, query)
        if (list.isNotEmpty()) return Result.Search(list, viewport)
        if (viewport != null) return Result.Place(label, viewport)
        return null
    }

    /**
     * Short queries first: Photon and Nominatim handle "name" far better than "name, full address".
     * Google Maps often shares "Name, 12 Street, Ward, City 550000" on ONE line, so split on commas.
     */
    fun queries(name: String, lines: List<String>, extra: String?): List<String> {
        var parts = mutableListOf<String>()
        for (line in lines + listOfNotNull(extra)) {
            for (raw in line.split(",")) {
                val part = cleanPart(raw)
                if (part.isNotEmpty() && part !in parts) parts.add(part)
            }
        }
        if (parts.isEmpty() && name.isNotEmpty()) parts = mutableListOf(cleanPart(name))
        val placeName = parts.firstOrNull() ?: return emptyList()
        val address = parts.drop(1)
        val city = address.lastOrNull()

        val out = mutableListOf<String>()
        fun add(q: String?) {
            if (q.isNullOrEmpty() || q in out) return
            out.add(q)
        }
        add(placeName)
        if (city != null) add("$placeName, $city")
        if (address.isNotEmpty()) add(address.joinToString(", "))
        // Street without house number, e.g. "Trần Văn Trứ, Đà Nẵng".
        val street = address.firstOrNull()?.let(::stripHouseNumber)
        if (street != null && city != null && street != city) add("$street, $city")
        return out
    }

    /** Drops postcodes ("Đà Nẵng 550000" -> "Đà Nẵng") and the country name. */
    private fun cleanPart(raw: String): String {
        val words = raw.trim().split(" ").filter { it.isNotEmpty() }.toMutableList()
        while (words.isNotEmpty() && words.last().length >= 5 && words.last().all { it.isDigit() }) words.removeAt(words.lastIndex)
        val part = words.joinToString(" ")
        return when (part.lowercase()) {
            "việt nam", "vietnam", "viet nam" -> ""
            else -> part
        }
    }

    /** "62-63 Trần Văn Trứ" -> "Trần Văn Trứ". */
    private fun stripHouseNumber(part: String): String {
        val words = part.split(" ").toMutableList()
        while (words.isNotEmpty() && words.first().firstOrNull()?.isDigit() == true) words.removeAt(0)
        return words.joinToString(" ")
    }

    /** Reads coordinates from a Google Maps HTML page. */
    fun parseBody(body: String): Parsed {
        val text = body.replace("%2C", ",").replace("\\u0026", "&")
        // The preview image (og:image staticmap) is centred on the place, but only on a place page (zoom 15+).
        // A "?q=name&ftid=..." page has a zoom-13 image centred on a guess from your IP address: not the place.
        var place = centerRe.find(text)
            ?.takeIf { (it.groupValues[3].toIntOrNull() ?: 0) >= 15 }
            ?.let { coordinate(it.groupValues[1], it.groupValues[2]) }
        if (place == null) place = pinRe.find(text)?.let { coordinate(it.groupValues[1], it.groupValues[2]) }
        if (place == null) place = placeData(text)
        val viewport = viewportRe.find(text)?.let { coordinate(it.groupValues[1], it.groupValues[2]) }
        var name: String? = null
        val m = metaNameRe.find(text) ?: ogTitleRe.find(text)
        if (m != null) {
            val n = m.groupValues[1].split(" · ").first()
            if (n.isNotEmpty() && n != "Google Maps") name = n
        }
        return Parsed(place = place, viewport = viewport, name = name)
    }

    /**
     * The place itself in Google's place data ("/maps/preview/place" answer):
     * "[null,null,16.9229933,107.0795127]", or its full Plus Code "7P89W3FH+5R".
     */
    fun placeData(text: String): GeoPoint? {
        placeDataRe.find(text)?.let { m -> coordinate(m.groupValues[1], m.groupValues[2])?.let { return it } }
        return fullPlusRe.find(text)?.let { PlusCode.decode(it.groupValues[1]) }
    }

    fun parse(url: String): Parsed {
        val decoded = percentDecode(url)
        var place: GeoPoint? = null
        var viewport: GeoPoint? = null
        var name: String? = null
        var query: String? = null

        // Exact place pin: !3dLAT!4dLON
        pinRe.find(decoded)?.let { place = coordinate(it.groupValues[1], it.groupValues[2]) }
        // Map centre: @LAT,LON
        viewportRe.find(decoded)?.let { viewport = coordinate(it.groupValues[1], it.groupValues[2]) }
        // Place name in the path: /maps/place/NAME/
        placeNameRe.find(url)?.let {
            val n = percentDecode(it.groupValues[1].replace("+", " ")).trim()
            if (n.isNotEmpty()) name = n
        }
        // Query parameters used by Google Maps and Apple Maps.
        val items = queryItems(url)
        for (key in listOf("q", "query", "destination", "daddr", "ll", "sll", "center")) {
            val value = items.firstOrNull { it.first == key }?.second
            if (value.isNullOrEmpty()) continue
            val text = value.replace("+", " ")
            val pair = coordinatePair(text)
            if (place == null && pair != null) {
                place = pair
            } else if (query == null && pair == null && key != "ll" && key != "sll" && key != "center") {
                query = text
            }
        }
        if (name == null) {
            items.firstOrNull { it.first == "name" }?.second?.takeIf { it.isNotEmpty() }?.let { name = it }
        }
        return Parsed(place, viewport, name, query)
    }

    fun firstUrl(text: String): String? =
        urlRe.find(text)?.value?.trimEnd('.', ',', ';', ')', '!', '?')

    /** "21.0287, 105.8522" (Google Maps > copy coordinates) or "21.0287 105.8522" -> point. */
    fun coordinatePair(text: String): GeoPoint? {
        val m = pairRe.find(text) ?: return null
        return coordinate(m.groupValues[1], m.groupValues[2])
    }

    private fun coordinate(lat: String, lon: String): GeoPoint? {
        val la = lat.toDoubleOrNull() ?: return null
        val lo = lon.toDoubleOrNull() ?: return null
        if (Math.abs(la) > 90 || Math.abs(lo) > 180 || (la == 0.0 && lo == 0.0)) return null
        return GeoPoint(la, lo)
    }

    private fun queryItems(url: String): List<Pair<String, String>> {
        val noFragment = url.substringBefore('#')
        if (!noFragment.contains('?')) return emptyList()
        return noFragment.substringAfter('?').split("&").filter { it.isNotEmpty() }.map {
            val k = it.substringBefore('=')
            val v = if (it.contains('=')) it.substringAfter('=') else ""
            safeDecode(k) to safeDecode(v)
        }
    }

    /** Percent-decoding that leaves "+" alone (like Swift `removingPercentEncoding`). */
    private fun percentDecode(s: String): String = try {
        URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")
    } catch (e: IllegalArgumentException) {
        s
    }

    /** Form decoding ("+" = space) for query values; bad escapes keep the raw text. */
    private fun safeDecode(s: String): String = try {
        URLDecoder.decode(s, "UTF-8")
    } catch (e: IllegalArgumentException) {
        s
    }

    // MARK: Redirects

    private fun hostOf(url: String): String =
        runCatching { URI(url).host }.getOrNull() ?: url.substringAfter("://").substringBefore('/').take(40)

    /**
     * A "?q=name&ftid=..." page has no coordinates of the place itself; the desktop page preloads them from
     * "/maps/preview/place?..." (a <link> in it). Returns that answer (or a desktop page with the place).
     */
    private suspend fun placeAnswer(page: String, pageUrl: String, http: HttpFetcher): String? {
        val desktop = mapOf("User-Agent" to DESKTOP_UA, "Accept-Language" to "vi,en;q=0.8")
        var link = previewLinkRe.find(page)?.groupValues?.get(1)
        val host = runCatching { URI(pageUrl).host?.lowercase() }.getOrNull() ?: ""
        if (link == null && host.contains("google.")) {
            // The phone page may lack the link: load the same address as a desktop browser.
            val d = runCatching { http.get(pageUrl, desktop, timeoutMs = 12_000, maxBytes = 1_500_000) }
                .onFailure { note("desktop ${hostOf(pageUrl)}: ${it.javaClass.simpleName}") }.getOrNull()
            note("desktop ${hostOf(pageUrl)} -> ${d?.code} ${d?.body?.length}B, link=${d?.body?.let { previewLinkRe.containsMatchIn(it) }}")
            if (d == null || d.code != 200) return null
            if (parseBody(d.body).place != null) return d.body
            link = previewLinkRe.find(d.body)?.groupValues?.get(1)
        }
        if (link == null) return null
        val previewUrl = runCatching { URI(pageUrl).resolve(link.replace("&amp;", "&")).toString() }.getOrNull() ?: return null
        val answer = runCatching { http.get(previewUrl, desktop, timeoutMs = 10_000, maxBytes = 1_500_000) }.getOrNull()
        note("place data -> ${answer?.code} ${answer?.body?.length}B, coords=${answer?.body?.let { placeData(it) != null }}")
        return answer?.takeIf { it.code == 200 && placeData(it.body) != null }?.body
    }

    private class Followed(val urls: List<String>, val body: String?)

    /** Follows short links (maps.app.goo.gl); returns every URL on the way and the final page. */
    private suspend fun follow(url: String, http: HttpFetcher): Followed {
        val host = runCatching { URI(url).host?.lowercase() }.getOrNull() ?: ""
        if (!(host.contains("goo.gl") || host.contains("g.co") || host.contains("google.") || host.contains("maps.apple"))) {
            return Followed(emptyList(), null)
        }
        val headers = mapOf("User-Agent" to MOBILE_UA, "Accept-Language" to "vi,en;q=0.8")
        val urls = mutableListOf<String>()
        var current = url
        var body: String? = null
        for (hop in 0 until 10) {
            val r = try {
                http.get(current, headers, timeoutMs = 12_000, maxBytes = 1_500_000)
            } catch (e: Exception) {
                note("GET ${hostOf(current)}: ${e.javaClass.simpleName} ${e.message?.take(80)}")
                break
            }
            note("GET ${hostOf(current)} -> ${r.code} ${r.body.length}B" + (r.location?.let { " -> ${hostOf(it)}" } ?: ""))
            val loc = r.location
            if (r.code in 300..399 && loc != null) {
                val next = runCatching { URI(current).resolve(loc).toString() }.getOrDefault(loc)
                urls.add(next)
                // Stop once we have coordinates; no need to load Google's page.
                if (parse(next).place != null) break
                current = next
            } else {
                body = r.body
                if (current !in urls && current != url) urls.add(current)
                if (parseBody(r.body).place == null) {
                    placeAnswer(r.body, current, http)?.let { body = it + "\n" + r.body }
                }
                break
            }
        }
        // Still no place: ask Google by the place id in any link on the way ("?ftid=..." desktop page).
        val inLinks = (listOf(url) + urls).any { parse(it).place != null }
        if (!inLinks && body?.let { parseBody(it).place } == null) {
            val ftid = (listOf(url) + urls).asReversed().firstNotNullOfOrNull { ftidRe.find(it)?.groupValues?.get(1) }
            if (ftid != null) {
                val byId = "https://www.google.com/maps?ftid=${ftid.replace("%3A", ":")}&hl=vi"
                placeAnswer("", byId, http)?.let { body = it + "\n" + (body ?: "") }
            }
        }
        note(if (inLinks || body?.let { parseBody(it).place } != null) "place found" else "no place in the pages")
        return Followed(urls, body)
    }
}
