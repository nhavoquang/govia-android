package com.nhavo.govia.core.search

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** One HTTP answer. Redirects are NOT followed: [location] carries the target of a 3xx. */
data class HttpResponse(val code: Int, val location: String?, val body: String)

/** Network access behind an interface so tests can use canned answers. */
interface HttpFetcher {
    suspend fun get(url: String, headers: Map<String, String> = emptyMap(), timeoutMs: Int = 15_000, maxBytes: Int = 600_000): HttpResponse
}

object Http {
    /** Public OSM services want a plain product token (no "+https://" in it: some WAFs answer 406). */
    const val USER_AGENT = "GoVia/1.1 (Android)"
}

class JavaHttpFetcher(private val userAgent: String = Http.USER_AGENT) : HttpFetcher {
    override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxBytes: Int): HttpResponse =
        withContext(Dispatchers.IO) {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.instanceFollowRedirects = false
                c.connectTimeout = timeoutMs
                c.readTimeout = timeoutMs
                c.setRequestProperty("User-Agent", userAgent)
                headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
                val code = c.responseCode
                val location = c.getHeaderField("Location")
                val stream: InputStream? = try {
                    if (code >= 400) c.errorStream else c.inputStream
                } catch (e: IOException) {
                    null
                }
                val body = stream?.use { readLimited(it, maxBytes) } ?: ""
                HttpResponse(code, location, body)
            } finally {
                c.disconnect()
            }
        }

    private fun readLimited(input: InputStream, max: Int): String {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (out.size() < max) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toString(Charsets.UTF_8.name())
    }
}
