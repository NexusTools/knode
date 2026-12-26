package com.nexustools.knode.express

import com.nexustools.knode.api.KNodeHttpIncomingMessage
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.modules.querystring.KNodeQuerystring

/**
 * Express request wrapper over [KNodeHttpIncomingMessage] exposing parsed URL segments,
 * headers, query parameters, route params, cookies, body, and per-request locals.
 */
class ExpressRequest(
    val raw: KNodeHttpIncomingMessage,
    var app: ExpressApplication? = null,
    val secure: Boolean = false
) {
    val method: String = (raw.method ?: "GET").uppercase()
    val originalUrl: String = raw.url ?: "/"
    var url: String = originalUrl
    var baseUrl: String = ""

    val path: String
        get() {
            val qIdx = url.indexOf('?')
            val rawPath = if (qIdx >= 0) url.substring(0, qIdx) else url
            return if (rawPath.isEmpty()) "/" else rawPath
        }

    val headers: Map<String, String> = raw.headers

    val hostname: String
        get() {
            val hostHeader = get("host") ?: return ""
            val colon = hostHeader.lastIndexOf(':')
            return if (colon > 0 && !hostHeader.endsWith(']')) {
                hostHeader.substring(0, colon)
            } else {
                hostHeader
            }
        }

    val protocol: String
        get() = if (secure) "https" else "http"

    var ip: String = get("x-forwarded-for")?.substringBefore(',')?.trim().orEmpty()

    val query: MutableMap<String, Any?> = parseQuery(originalUrl)
    val params: MutableMap<String, String> = LinkedHashMap()
    val cookies: MutableMap<String, String> = LinkedHashMap()
    val signedCookies: MutableMap<String, String> = LinkedHashMap()
    val locals: MutableMap<String, Any?> = LinkedHashMap()

    var body: Any? = null
    var rawBody: KNodeBuffer? = null

    /**
     * Returns the value of the specified HTTP request header (case-insensitive).
     */
    fun get(header: String): String? = headers[header.lowercase()]

    /**
     * Checks whether the specified content types are acceptable based on the request's
     * `Accept` header. Returns the first matching type, or `null` if none match.
     */
    fun accepts(vararg types: String): String? {
        if (types.isEmpty()) return null
        val acceptHeader = get("accept")?.trim()
        if (acceptHeader.isNullOrEmpty() || acceptHeader == "*/*") return types[0]
        val accepted = acceptHeader.split(',')
            .map { it.substringBefore(';').trim().lowercase() }
            .filter { it.isNotEmpty() }
        for (candidate in types) {
            val mime = ExpressMimeTypes.lookup(candidate).substringBefore(';').trim().lowercase()
            val candidateType = mime.substringBefore('/')
            for (range in accepted) {
                if (range == "*/*" || range == mime) return candidate
                if (range.endsWith("/*") && range.substringBefore('/') == candidateType) {
                    return candidate
                }
            }
        }
        return null
    }

    suspend fun readBodyBytes(): KNodeBuffer {
        val existing = rawBody
        if (existing != null) return existing
        val body = raw.readAll().await()
        rawBody = body
        return body
    }

    private fun parseQuery(fullUrl: String): MutableMap<String, Any?> {
        val qIdx = fullUrl.indexOf('?')
        if (qIdx < 0 || qIdx + 1 >= fullUrl.length) return LinkedHashMap()
        val rawQuery = fullUrl.substring(qIdx + 1).substringBefore('#')
        val parsed = KNodeQuerystring.parse(rawQuery)
        val result = LinkedHashMap<String, Any?>()
        for ((k, v) in parsed) {
            result[k] = if (v.size == 1) v[0] else v
        }
        return result
    }
}
