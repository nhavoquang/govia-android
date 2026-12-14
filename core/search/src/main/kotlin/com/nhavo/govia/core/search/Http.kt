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

    /** Raw body of a 200 answer (vector tiles); null on any other status. Fakes that do not need it keep the default. */
    suspend fun getBytes(url: String, headers: Map<String, String> = emptyMap(), timeoutMs: Int = 15_000, maxBytes: Int = 4_000_000): ByteArray? = null

    /** POST with a form body (Overpass). Fakes that do not need it answer 501. */
    suspend fun postForm(url: String, form: String, timeoutMs: Int = 25_000, maxBytes: Int = 6_000_000): HttpResponse =
        HttpResponse(501, null, "")

    /** POST with a JSON body (Valhalla). Fakes that do not need it answer 501. */
    suspend fun postJson(url: String, json: String, timeoutMs: Int = 8_000, maxBytes: Int = 32_000_000): HttpResponse =
        HttpResponse(501, null, "")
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

    override suspend fun getBytes(url: String, headers: Map<String, String>, timeoutMs: Int, maxBytes: Int): ByteArray? =
        withContext(Dispatchers.IO) {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = timeoutMs
                c.readTimeout = timeoutMs
                c.setRequestProperty("User-Agent", userAgent)
                headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
                if (c.responseCode != 200) return@withContext null
                c.inputStream.use { readBytes(it, maxBytes) }.takeIf { it.isNotEmpty() }
            } finally {
                c.disconnect()
            }
        }

    override suspend fun postForm(url: String, form: String, timeoutMs: Int, maxBytes: Int): HttpResponse =
        withContext(Dispatchers.IO) {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.requestMethod = "POST"
                c.doOutput = true
                c.connectTimeout = timeoutMs
                c.readTimeout = timeoutMs
                c.setRequestProperty("User-Agent", userAgent)
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                c.outputStream.use { it.write(form.toByteArray(Charsets.UTF_8)) }
                val code = c.responseCode
                val stream: InputStream? = try { if (code >= 400) c.errorStream else c.inputStream } catch (e: IOException) { null }
                val body = stream?.use { readLimited(it, maxBytes) } ?: ""
                HttpResponse(code, null, body)
            } finally {
                c.disconnect()
            }
        }

    override suspend fun postJson(url: String, json: String, timeoutMs: Int, maxBytes: Int): HttpResponse =
        withContext(Dispatchers.IO) {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.requestMethod = "POST"
                c.doOutput = true
                c.connectTimeout = timeoutMs
                c.readTimeout = timeoutMs
                c.setRequestProperty("User-Agent", userAgent)
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                val code = c.responseCode
                val stream: InputStream? = try { if (code >= 400) c.errorStream else c.inputStream } catch (e: IOException) { null }
                val body = stream?.use { readLimited(it, maxBytes) } ?: ""
                HttpResponse(code, null, body)
            } finally {
                c.disconnect()
            }
        }

    private fun readBytes(input: InputStream, max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (out.size() < max) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun readLimited(input: InputStream, max: Int): String = String(readBytes(input, max), Charsets.UTF_8)
}
