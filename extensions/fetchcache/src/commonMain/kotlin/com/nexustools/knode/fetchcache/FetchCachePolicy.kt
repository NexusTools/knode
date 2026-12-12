package com.nexustools.knode.fetchcache

import com.nexustools.knode.fetchcache.internal.FetchCacheHeadersUtil
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.modules.url.KNodeUrl

/**
 * RFC 9111 private HTTP cache policy helpers: key canonicalization, Vary matching,
 * storable status/header checks, Age and freshness lifetime calculation, conditional
 * validators, 304 header merging, and unsafe method invalidation.
 */
object FetchCachePolicy {
    val STORABLE_STATUS_CODES: Set<Int> = setOf(
        200, 203, 204, 300, 301, 308, 404, 405, 410, 414, 501
    )

    val UNSAFE_INVALIDATION_METHODS: Set<String> = setOf(
        "POST", "PUT", "DELETE", "PATCH"
    )

    enum class EntryAction {
        FRESH_HIT,
        FORCE_HIT,
        STALE_WHILE_REVALIDATE,
        REVALIDATE,
        STALE_IF_ERROR_ELIGIBLE
    }

    fun canonicalizeUrl(url: String): String {
        val parsed = KNodeUrl.parseUrl(url.trim())
        parsed.hash = ""
        return parsed.href
    }

    fun primaryKey(method: String, canonicalUrl: String): String =
        "${method.trim().uppercase()} $canonicalUrl"

    fun parseVaryHeaderNames(responseHeaders: Map<String, String>): List<String>? {
        val varyRaw = FetchCacheHeadersUtil.getIgnoreCase(responseHeaders, "vary") ?: return emptyList()
        val names = linkedSetOf<String>()
        for (part in varyRaw.split(',')) {
            val token = part.trim().lowercase()
            if (token.isEmpty()) continue
            if (token == "*") return null
            names.add(token)
        }
        return names.sorted()
    }

    fun buildVaryHeaders(
        varyNames: List<String>,
        requestHeaders: Map<String, String>
    ): Map<String, String> {
        if (varyNames.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String>(varyNames.size)
        for (name in varyNames) {
            val valStr = FetchCacheHeadersUtil.getIgnoreCase(requestHeaders, name)
            if (valStr != null) {
                out[name] = normalizeHeaderValue(valStr)
            }
        }
        return out
    }

    fun buildVariantKey(
        varyNames: List<String>,
        varyHeaders: Map<String, String>
    ): String {
        if (varyNames.isEmpty()) return ""
        return varyNames.joinToString("\n") { name ->
            val v = varyHeaders[name]
            if (v == null) "$name=\u0000" else "$name=$v"
        }
    }

    fun matchesVary(
        entry: FetchCacheEntry,
        requestHeaders: Map<String, String>
    ): Boolean {
        val varyNames = parseVaryHeaderNames(entry.headers) ?: return false
        for (name in varyNames) {
            val stored = entry.varyHeaders[name]
            val incoming = FetchCacheHeadersUtil.getIgnoreCase(requestHeaders, name)?.let(::normalizeHeaderValue)
            if (stored != incoming) return false
        }
        return true
    }

    fun isResponseStorable(
        method: String,
        status: Int,
        requestHeaders: Map<String, String>,
        responseHeaders: Map<String, String>,
        cacheMode: String,
        options: FetchCacheOptions
    ): Boolean {
        if (cacheMode == KNodeFetchRequestInit.CACHE_NO_STORE) return false
        val upperMethod = method.trim().uppercase()
        if (upperMethod !in options.cacheableMethods.map { it.uppercase() }) return false
        if (status !in STORABLE_STATUS_CODES) return false
        if (parseVaryHeaderNames(responseHeaders) == null) return false

        val reqCc = effectiveRequestCacheControl(requestHeaders)
        val resCc = effectiveResponseCacheControl(responseHeaders, options)
        if (options.respectNoStore && (reqCc.noStore || resCc.noStore)) {
            return false
        }

        val auth = FetchCacheHeadersUtil.getIgnoreCase(requestHeaders, "authorization")
        if (!auth.isNullOrBlank()) {
            val allowedByRes = resCc.public || resCc.mustRevalidate || resCc.sMaxAge != null
            if (!allowedByRes) return false
        }

        return true
    }

    fun effectiveRequestCacheControl(requestHeaders: Map<String, String>): CacheControlDirectives {
        val rawCc = FetchCacheHeadersUtil.getIgnoreCase(requestHeaders, "cache-control")
        val parsed = CacheControlDirectives.parse(rawCc)
        if (rawCc == null) {
            val pragma = FetchCacheHeadersUtil.getIgnoreCase(requestHeaders, "pragma")
            if (pragma != null && pragma.lowercase().contains("no-cache")) {
                return parsed.copy(noCache = true)
            }
        }
        return parsed
    }

    fun effectiveResponseCacheControl(
        responseHeaders: Map<String, String>,
        options: FetchCacheOptions
    ): CacheControlDirectives {
        val rawCc = FetchCacheHeadersUtil.getIgnoreCase(responseHeaders, "cache-control")
        if (rawCc != null) {
            return CacheControlDirectives.parse(rawCc)
        }
        val hasExpires = FetchCacheHeadersUtil.getIgnoreCase(responseHeaders, "expires") != null
        if (!hasExpires && !options.defaultCacheControl.isNullOrBlank()) {
            return CacheControlDirectives.parse(options.defaultCacheControl)
        }
        return CacheControlDirectives.EMPTY
    }

    fun computeAgeMs(entry: FetchCacheEntry, nowMs: Long): Long {
        val dateHeaderMs = HttpDateParser.parse(FetchCacheHeadersUtil.getIgnoreCase(entry.headers, "date"))
        val apparentAge = if (dateHeaderMs != null) {
            (entry.responseReceivedAtMs - dateHeaderMs).coerceAtLeast(0L)
        } else {
            0L
        }
        val responseDelay = (entry.responseReceivedAtMs - entry.requestSentAtMs).coerceAtLeast(0L)
        val ageSeconds = FetchCacheHeadersUtil.getIgnoreCase(entry.headers, "age")
            ?.trim()
            ?.toLongOrNull()
            ?.coerceAtLeast(0L)
            ?: 0L
        val correctedAgeValue = ageSeconds * 1000L + responseDelay
        val initialAge = maxOf(apparentAge, correctedAgeValue)
        val residentTime = (nowMs - entry.responseReceivedAtMs).coerceAtLeast(0L)
        return initialAge + residentTime
    }

    fun computeFreshnessLifetimeMs(
        entry: FetchCacheEntry,
        options: FetchCacheOptions
    ): Long {
        val resCc = effectiveResponseCacheControl(entry.headers, options)
        // Private cache: s-maxage is ignored; max-age takes precedence over Expires.
        resCc.maxAge?.let { maxAgeSec ->
            return (maxAgeSec * 1000L).coerceAtLeast(0L)
        }

        val expiresHeader = FetchCacheHeadersUtil.getIgnoreCase(entry.headers, "expires")
        if (expiresHeader != null) {
            val expiresMs = HttpDateParser.parse(expiresHeader) ?: return 0L
            val dateMs = HttpDateParser.parse(FetchCacheHeadersUtil.getIgnoreCase(entry.headers, "date"))
                ?: entry.responseReceivedAtMs
            return (expiresMs - dateMs).coerceAtLeast(0L)
        }

        val lastModifiedMs = HttpDateParser.parse(FetchCacheHeadersUtil.getIgnoreCase(entry.headers, "last-modified"))
        if (lastModifiedMs != null && options.heuristicFreshnessPercent > 0 && options.maxHeuristicFreshnessSeconds > 0L) {
            // RFC 9111 §4.2.2: skip heuristic freshness for query URLs lacking explicit freshness/must-revalidate/public/private
            val hasQuery = entry.url.contains('?')
            val explicitCacheable = resCc.mustRevalidate || resCc.public || resCc.private
            if (!hasQuery || explicitCacheable) {
                val dateMs = HttpDateParser.parse(FetchCacheHeadersUtil.getIgnoreCase(entry.headers, "date"))
                    ?: entry.responseReceivedAtMs
                val deltaMs = (dateMs - lastModifiedMs).coerceAtLeast(0L)
                val heuristicMs = (deltaMs * options.heuristicFreshnessPercent) / 100L
                val maxHeuristicMs = options.maxHeuristicFreshnessSeconds * 1000L
                return minOf(heuristicMs, maxHeuristicMs)
            }
        }

        return 0L
    }

    fun evaluateEntry(
        entry: FetchCacheEntry,
        requestHeaders: Map<String, String>,
        cacheMode: String,
        nowMs: Long,
        options: FetchCacheOptions
    ): EntryAction {
        if (cacheMode == KNodeFetchRequestInit.CACHE_FORCE_CACHE ||
            cacheMode == KNodeFetchRequestInit.CACHE_ONLY_IF_CACHED
        ) {
            val currentAge = computeAgeMs(entry, nowMs)
            val freshness = computeFreshnessLifetimeMs(entry, options)
            return if (currentAge < freshness) EntryAction.FRESH_HIT else EntryAction.FORCE_HIT
        }

        val reqCc = effectiveRequestCacheControl(requestHeaders)
        val resCc = effectiveResponseCacheControl(entry.headers, options)

        if (cacheMode == KNodeFetchRequestInit.CACHE_NO_CACHE || reqCc.noCache || resCc.noCache) {
            return EntryAction.REVALIDATE
        }

        val currentAgeMs = computeAgeMs(entry, nowMs)
        val freshnessMs = computeFreshnessLifetimeMs(entry, options)

        var fresh = currentAgeMs < freshnessMs
        reqCc.maxAge?.let { reqMaxAge ->
            if (reqMaxAge == 0L || currentAgeMs > reqMaxAge * 1000L) {
                fresh = false
            }
        }
        reqCc.minFresh?.let { reqMinFresh ->
            if (freshnessMs - currentAgeMs < reqMinFresh * 1000L) {
                fresh = false
            }
        }

        if (fresh) {
            return EntryAction.FRESH_HIT
        }

        val stalenessMs = (currentAgeMs - freshnessMs).coerceAtLeast(0L)

        // Request max-stale allows serving stale unless response forbids via must-revalidate
        if (reqCc.hasMaxStale && !resCc.mustRevalidate) {
            val maxStaleLimit = reqCc.maxStale
            if (maxStaleLimit == null || stalenessMs <= maxStaleLimit * 1000L) {
                return EntryAction.FORCE_HIT
            }
        }

        // RFC 5861 stale-while-revalidate
        if (options.staleWhileRevalidate && !resCc.mustRevalidate) {
            val swrSec = resCc.staleWhileRevalidate
            if (swrSec != null && stalenessMs <= swrSec * 1000L) {
                return EntryAction.STALE_WHILE_REVALIDATE
            }
        }

        return EntryAction.REVALIDATE
    }

    fun isStaleIfErrorEligible(
        entry: FetchCacheEntry,
        requestHeaders: Map<String, String>,
        nowMs: Long,
        options: FetchCacheOptions
    ): Boolean {
        if (!options.staleIfError) return false
        val reqCc = effectiveRequestCacheControl(requestHeaders)
        val resCc = effectiveResponseCacheControl(entry.headers, options)
        if (resCc.mustRevalidate) return false
        val windowSec = reqCc.staleIfError ?: resCc.staleIfError ?: return false
        val currentAgeMs = computeAgeMs(entry, nowMs)
        val freshnessMs = computeFreshnessLifetimeMs(entry, options)
        val stalenessMs = (currentAgeMs - freshnessMs).coerceAtLeast(0L)
        return stalenessMs <= windowSec * 1000L
    }

    fun buildConditionalHeaders(
        baseHeaders: Map<String, String>,
        entry: FetchCacheEntry
    ): Map<String, String> {
        val out = LinkedHashMap<String, String>(baseHeaders.size + 2)
        for ((k, v) in baseHeaders) {
            out[k] = v
        }
        val etag = FetchCacheHeadersUtil.getIgnoreCase(entry.headers, "etag")
        if (!etag.isNullOrBlank() && FetchCacheHeadersUtil.getIgnoreCase(out, "if-none-match") == null) {
            out["If-None-Match"] = etag
        }
        val lastModified = FetchCacheHeadersUtil.getIgnoreCase(entry.headers, "last-modified")
        if (!lastModified.isNullOrBlank() && FetchCacheHeadersUtil.getIgnoreCase(out, "if-modified-since") == null) {
            out["If-Modified-Since"] = lastModified
        }
        return out
    }

    fun merge304Headers(
        storedHeaders: Map<String, String>,
        notModifiedHeaders: Map<String, String>
    ): Map<String, String> {
        val merged = LinkedHashMap<String, String>(storedHeaders.size + notModifiedHeaders.size)
        for ((k, v) in FetchCacheHeadersUtil.stripSetCookie(storedHeaders)) {
            merged[k] = v
        }
        for ((k, v) in FetchCacheHeadersUtil.stripSetCookie(notModifiedHeaders)) {
            merged[k] = v
        }
        return merged
    }

    fun invalidationTargets(
        method: String,
        canonicalUrl: String,
        status: Int,
        responseHeaders: Map<String, String>,
        onInvalidHeader: ((String) -> Unit)? = null
    ): List<String> {
        if (method.trim().uppercase() !in UNSAFE_INVALIDATION_METHODS) return emptyList()
        if (status !in 200..399) return emptyList()

        val baseParsed = KNodeUrl.parseUrl(canonicalUrl)
        val targets = linkedSetOf(canonicalUrl)

        for (headerName in listOf("location", "content-location")) {
            val rawLoc = FetchCacheHeadersUtil.getIgnoreCase(responseHeaders, headerName)?.trim()
            if (rawLoc.isNullOrEmpty()) continue
            try {
                val resolved = KNodeUrl.parseUrl(rawLoc, canonicalUrl)
                if (resolved.origin != "null" && resolved.origin == baseParsed.origin) {
                    resolved.hash = ""
                    targets.add(resolved.href)
                }
            } catch (err: Throwable) {
                onInvalidHeader?.invoke("Ignoring invalid $headerName '$rawLoc' for invalidation: ${err.message}")
            }
        }
        return targets.toList()
    }

    private fun normalizeHeaderValue(value: String): String =
        value.trim().replace(Regex("\\s+"), " ")
}
