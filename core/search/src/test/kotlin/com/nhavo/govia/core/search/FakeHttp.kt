package com.nhavo.govia.core.search

/** Canned answers by exact URL; unknown URL = 404. Records every request. */
class FakeHttp(private val answers: Map<String, HttpResponse>) : HttpFetcher {
    val requested = mutableListOf<String>()
    override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxBytes: Int): HttpResponse {
        requested += url
        return answers[url] ?: HttpResponse(404, null, "")
    }
}
