package com.nexustools.knode.fetchcache

import com.nexustools.knode.api.KNodeFetchHeaders
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.api.KNodeFetchResponse
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.fetchcache.internal.FetchCacheMetaCodec
import com.nexustools.knode.fetchcache.internal.FetchCachePlatform
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.modules.fetch.FetchHeaders
import com.nexustools.knode.modules.stream.KNodeStream
import com.nexustools.knode.modules.stream.PassThrough
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay

private class ScriptedFetchResponse(
    override val status: Int,
    override val statusText: String,
    override val url: String,
    override val redirected: Boolean = false,
    override val headers: KNodeFetchHeaders,
    private var currentBody: KNodeReadable?
) : KNodeFetchResponse {
    private val lock = KNodePlatformLock()
    private var used = false

    override val ok: Boolean get() = status in 200..299
    override val body: KNodeReadable? get() = lock.withLock { currentBody }
    override val bodyUsed: Boolean get() = lock.withLock { used }

    override fun arrayBuffer(): KNodePromise<KNodeBuffer> = bytes()

    override fun bytes(): KNodePromise<KNodeBuffer> {
        val (already, stream) = lock.withLock {
            if (used) true to null else {
                used = true
                false to currentBody
            }
        }
        val loop = KNodeEventLoop.currentOrNull() ?: KNodeEventLoop.default
        if (already) return KNodePromise.reject(KNodeException("Used", code = "ERR_BODY_USED"), loop)
        return stream?.readAll() ?: KNodePromise.resolve(KNodeBuffer.EMPTY, loop)
    }

    override fun text(): KNodePromise<String> = bytes().then { it.toString() }

    override fun clone(): KNodeFetchResponse {
        val (b, already) = lock.withLock { currentBody to used }
        if (already) throw KNodeException("Used", code = "ERR_BODY_USED")
        val clonedHeaders = FetchHeaders().apply { for ((k, v) in headers.entries()) set(k, v) }
        if (b == null) return ScriptedFetchResponse(status, statusText, url, redirected, clonedHeaders, null)
        val p1 = PassThrough()
        val p2 = PassThrough()
        b.onError { p1.destroyStream(it); p2.destroyStream(it) }
        b.onEnd { p1.end(); p2.end() }
        b.onData { p1.write(it); p2.write(it) }
        b.resume()
        lock.withLock { currentBody = p1 }
        return ScriptedFetchResponse(status, statusText, url, redirected, clonedHeaders, p2)
    }
}

private data class RecordedUpstreamCall(
    val url: String,
    val init: KNodeFetchRequestInit
)

private class ScriptedFetchModule(
    private val handler: (callIndex: Int, url: String, init: KNodeFetchRequestInit) -> KNodePromise<KNodeFetchResponse>
) : KNodeFetchModule {
    val calls = mutableListOf<RecordedUpstreamCall>()

    override fun fetch(url: String, init: KNodeFetchRequestInit): KNodePromise<KNodeFetchResponse> {
        calls.add(RecordedUpstreamCall(url, init))
        return handler(calls.size, url, init)
    }

    override fun createHeaders(init: Map<String, String>): KNodeFetchHeaders = FetchHeaders(init)
}

private class NonSyncWrapperStore(
    private val delegate: MemoryFetchCacheStore
) : FetchCacheStore by delegate

private fun makeTestResponse(
    url: String,
    status: Int = 200,
    headers: Map<String, String> = emptyMap(),
    bodyText: String? = null
): KNodePromise<KNodeFetchResponse> {
    val loop = KNodeEventLoop.currentOrNull() ?: KNodeEventLoop.default
    val body = bodyText?.let { KNodeStream.readableFromBytes(it.encodeToByteArray()) }
    return KNodePromise.resolve(
        ScriptedFetchResponse(
            status = status,
            statusText = if (status == 304) "Not Modified" else "OK",
            url = url,
            headers = FetchHeaders(headers),
            currentBody = body
        ),
        loop
    )
}

@JestSuite("FetchCachePolicy")
val fetchCachePolicySuite = jestSuite("FetchCachePolicy") {

    describe("HttpDateParser and CacheControlDirectives") {
        it("parses IMF-fixdate, RFC 850, and asctime HTTP dates and formats IMF-fixdate") {
            // Sun, 06 Nov 1994 08:49:37 GMT -> 784111777000L
            val expected1994 = 784_111_777_000L
            expect(HttpDateParser.parse("Sun, 06 Nov 1994 08:49:37 GMT")).toBe(expected1994)
            expect(HttpDateParser.parse("Sunday, 06-Nov-94 08:49:37 GMT")).toBe(expected1994)
            expect(HttpDateParser.parse("Sun Nov  6 08:49:37 1994")).toBe(expected1994)
            expect(HttpDateParser.formatImfFixdate(expected1994)).toBe("Sun, 06 Nov 1994 08:49:37 GMT")

            // 2-digit year 26 -> 2026, leap day 2024-02-29 valid, 2023-02-29 invalid
            val rfc850Future = HttpDateParser.parse("Thursday, 01-Jan-26 00:00:00 GMT")
            expect(rfc850Future).toBe(HttpDateParser.parse("Thu, 01 Jan 2026 00:00:00 GMT"))
            expect(HttpDateParser.parse("Thu, 29 Feb 2024 12:00:00 GMT")).toBeNotNull()
            expect(HttpDateParser.parse("Wed, 29 Feb 2023 12:00:00 GMT")).toBeNull()
            expect(HttpDateParser.parse("0")).toBeNull()
            expect(HttpDateParser.parse("invalid-date")).toBeNull()
        }

        it("parses RFC 9111 Cache-Control directives including quoted lists and stale extensions") {
            val cc = CacheControlDirectives.parse(
                "public, max-age=120, s-maxage=600, must-revalidate, stale-while-revalidate=30, stale-if-error=300, no-cache=\"Set-Cookie, X-Token\", max-stale"
            )
            expect(cc.public).toBe(true)
            expect(cc.maxAge).toBe(120L)
            expect(cc.sMaxAge).toBe(600L)
            expect(cc.mustRevalidate).toBe(true)
            expect(cc.staleWhileRevalidate).toBe(30L)
            expect(cc.staleIfError).toBe(300L)
            expect(cc.noCache).toBe(true)
            expect(cc.noCacheFields).toEqual(listOf("set-cookie", "x-token"))
            expect(cc.hasMaxStale).toBe(true)
            expect(cc.maxStale).toBeNull()

            val bad = CacheControlDirectives.parse("max-age=abc, max-stale=15, min-fresh=5, immutable, only-if-cached")
            expect(bad.maxAge).toBeNull()
            expect(bad.maxStale).toBe(15L)
            expect(bad.minFresh).toBe(5L)
            expect(bad.immutable).toBe(true)
            expect(bad.onlyIfCached).toBe(true)
        }
    }

    describe("FetchCachePolicy RFC 9111 rules and metadata codec") {
        it("validates storable statuses, Authorization, Vary, Age, heuristic freshness, and invalidation targets") {
            val opts = FetchCacheOptions(heuristicFreshnessPercent = 10, maxHeuristicFreshnessSeconds = 3600L)

            expect(FetchCachePolicy.canonicalizeUrl("HTTPS://Example.COM:443/a/b?x=1#frag")).toBe("https://example.com/a/b?x=1")

            for (code in listOf(200, 203, 204, 300, 301, 308, 404, 405, 410, 414, 501)) {
                expect(
                    FetchCachePolicy.isResponseStorable("GET", code, emptyMap(), emptyMap(), "default", opts)
                ).toBe(true)
            }
            for (code in listOf(206, 302, 403, 500)) {
                expect(
                    FetchCachePolicy.isResponseStorable("GET", code, emptyMap(), emptyMap(), "default", opts)
                ).toBe(false)
            }
            expect(
                FetchCachePolicy.isResponseStorable("GET", 200, emptyMap(), mapOf("Vary" to "*"), "default", opts)
            ).toBe(false)
            expect(
                FetchCachePolicy.isResponseStorable("GET", 200, mapOf("Authorization" to "Bearer tok"), emptyMap(), "default", opts)
            ).toBe(false)
            expect(
                FetchCachePolicy.isResponseStorable(
                    "GET",
                    200,
                    mapOf("Authorization" to "Bearer tok"),
                    mapOf("Cache-Control" to "must-revalidate"),
                    "default",
                    opts
                )
            ).toBe(true)

            // Age & freshness math
            val reqSent = 1_700_000_000_000L
            val respRecv = reqSent + 2_000L
            val dateStr = HttpDateParser.formatImfFixdate(reqSent - 3_000L)
            val lastModStr = HttpDateParser.formatImfFixdate(reqSent - 103_000L)
            val entry = FetchCacheEntry(
                primaryKey = "GET https://example.com/asset",
                variantKey = "",
                method = "GET",
                url = "https://example.com/asset",
                status = 200,
                statusText = "OK",
                headers = mapOf(
                    "date" to dateStr,
                    "age" to "10",
                    "last-modified" to lastModStr
                ),
                varyHeaders = emptyMap(),
                requestSentAtMs = reqSent,
                responseReceivedAtMs = respRecv,
                storedAtMs = respRecv,
                lastAccessedAtMs = respRecv,
                bodySizeBytes = 5L
            )
            // apparent_age = 5s, corrected_age = 10s + 2s = 12s, resident = 5s => 17s
            expect(FetchCachePolicy.computeAgeMs(entry, respRecv + 5_000L)).toBe(17_000L)
            // heuristic: 10% of (Date - Last-Modified = 100s) = 10s
            expect(FetchCachePolicy.computeFreshnessLifetimeMs(entry, opts)).toBe(10_000L)

            // Query URL skips heuristic without explicit freshness/must-revalidate
            val queryEntry = entry.copy(url = "https://example.com/asset?q=1")
            expect(FetchCachePolicy.computeFreshnessLifetimeMs(queryEntry, opts)).toBe(0L)

            // Unsafe method invalidation targets (same-origin only)
            val targets = FetchCachePolicy.invalidationTargets(
                method = "POST",
                canonicalUrl = "https://example.com/items",
                status = 201,
                responseHeaders = mapOf(
                    "location" to "/items/42#top",
                    "content-location" to "https://evil.example.org/other"
                )
            )
            expect(targets).toEqual(listOf("https://example.com/items", "https://example.com/items/42"))

            // Meta JSON codec round-trip & corrupt rejection
            val encoded = FetchCacheMetaCodec.encode(entry)
            expect(FetchCacheMetaCodec.decode(encoded)).toEqual(entry)
            var corruptCode: String? = null
            try {
                FetchCacheMetaCodec.decode("{bad json")
            } catch (err: KNodeException) {
                corruptCode = err.code
            }
            expect(corruptCode).toBe("ERR_CACHE_CORRUPT_META")
        }
    }

    describe("FetchCache behavior with MemoryFetchCacheStore") {
        it("caches max-age hits, strips Set-Cookie, revalidates 304 ETag/Last-Modified, and supports peekFreshSync") {
            if (FetchCachePlatform.isBrowserHttpCacheManaged) return@it

            var nowMs = 1_700_000_000_000L
            val upstream = ScriptedFetchModule { idx, _, init ->
                when (idx) {
                    1 -> makeTestResponse(
                        url = "https://api.test/item",
                        status = 200,
                        headers = mapOf(
                            "Cache-Control" to "max-age=10",
                            "ETag" to "\"v1\"",
                            "Last-Modified" to HttpDateParser.formatImfFixdate(nowMs - 60_000L),
                            "Content-Type" to "text/plain",
                            "Set-Cookie" to "sid=secret"
                        ),
                        bodyText = "payload-v1"
                    )
                    else -> {
                        expect(init.headers["If-None-Match"]).toBe("\"v1\"")
                        expect(init.headers["If-Modified-Since"]).toBeNotNull()
                        makeTestResponse(
                            url = "https://api.test/item",
                            status = 304,
                            headers = mapOf(
                                "Cache-Control" to "max-age=30",
                                "X-Refreshed" to "yes",
                                "Set-Cookie" to "sid=new-secret"
                            ),
                            bodyText = null
                        )
                    }
                }
            }
            val events = mutableListOf<FetchCacheEvent>()
            val cache = FetchCache(
                options = FetchCacheOptions(
                    store = MemoryFetchCacheStore(),
                    clock = { nowMs },
                    onEvent = { events.add(it) }
                ),
                upstream = upstream
            )
            try {
                val r1 = cache.fetch("https://api.test/item#section").await()
                expect((r1 as FetchCacheResponseInfo).cacheStatus).toBe(FetchCacheStatus.MISS)
                expect(r1.text().await()).toBe("payload-v1")
                expect(upstream.calls.size).toBe(1)

                nowMs += 4_000L
                val snap = cache.peekFreshSync("https://api.test/item")
                expect(snap).toBeNotNull()
                expect(snap!!.body.decodeToString()).toBe("payload-v1")
                expect(snap.contentType).toBe("text/plain")
                expect(snap.headers.containsKey("set-cookie")).toBe(false)

                val r2 = cache.fetch("https://api.test/item").await()
                expect((r2 as FetchCacheResponseInfo).cacheStatus).toBe(FetchCacheStatus.HIT)
                expect(r2.headers.has("set-cookie")).toBe(false)
                expect(r2.text().await()).toBe("payload-v1")
                expect(upstream.calls.size).toBe(1)

                // Expire past max-age=10 -> peekFreshSync returns null; fetch triggers 304
                nowMs += 10_000L
                expect(cache.peekFreshSync("https://api.test/item")).toBeNull()

                val r3 = cache.fetch("https://api.test/item").await()
                expect((r3 as FetchCacheResponseInfo).cacheStatus).toBe(FetchCacheStatus.REVALIDATED)
                expect(r3.headers.get("x-refreshed")).toBe("yes")
                expect(r3.headers.has("set-cookie")).toBe(false)
                expect(r3.text().await()).toBe("payload-v1")
                expect(upstream.calls.size).toBe(2)

                expect(cache.stats.misses).toBe(1L)
                expect(cache.stats.hits).toBe(1L)
                expect(cache.stats.revalidations).toBe(1L)
                expect(events.any { it is FetchCacheEvent.Revalidated }).toBe(true)
            } finally {
                cache.close()
            }
        }

        it("differentiates Vary headers, coalesces concurrent misses, and enforces WHATWG cache modes") {
            if (FetchCachePlatform.isBrowserHttpCacheManaged) return@it

            var nowMs = 1_700_000_000_000L
            val upstream = ScriptedFetchModule { idx, url, init ->
                val enc = init.headers["Accept-Encoding"] ?: "identity"
                if (url.endsWith("/coalesce")) {
                    val loop = KNodeEventLoop.currentOrNull() ?: KNodeEventLoop.default
                    val resolvers = KNodePromise.withResolvers<KNodeFetchResponse>(loop)
                    // Delay slightly via event loop timer to guarantee all concurrent callers coalesce
                    loop.setTimeout(30L) {
                        makeTestResponse(
                            url = url,
                            headers = mapOf("Cache-Control" to "max-age=60"),
                            bodyText = "coalesced-$idx"
                        ).then(
                            onFulfilled = { resolvers.resolve(it) },
                            onRejected = { resolvers.reject(it) }
                        )
                    }
                    resolvers.promise
                } else {
                    makeTestResponse(
                        url = url,
                        headers = mapOf("Cache-Control" to "max-age=60", "Vary" to "Accept-Encoding"),
                        bodyText = "body-$enc-$idx"
                    )
                }
            }
            val cache = FetchCache(
                options = FetchCacheOptions(store = MemoryFetchCacheStore(), clock = { nowMs }),
                upstream = upstream
            )
            try {
                // Vary negotiation
                val g1 = cache.fetch("https://api.test/v", KNodeFetchRequestInit(headers = mapOf("Accept-Encoding" to "gzip"))).await()
                val b1 = cache.fetch("https://api.test/v", KNodeFetchRequestInit(headers = mapOf("Accept-Encoding" to "br"))).await()
                expect(g1.text().await()).toBe("body-gzip-1")
                expect(b1.text().await()).toBe("body-br-2")
                val g2 = cache.fetch("https://api.test/v", KNodeFetchRequestInit(headers = mapOf("Accept-Encoding" to "gzip"))).await()
                expect((g2 as FetchCacheResponseInfo).cacheStatus).toBe(FetchCacheStatus.HIT)
                expect(g2.text().await()).toBe("body-gzip-1")
                expect(upstream.calls.size).toBe(2)

                // Concurrent coalescing: 5 parallel calls -> 1 upstream call
                val parallelBodies = coroutineScope {
                    (1..5).map {
                        async {
                            cache.fetch("https://api.test/coalesce").await().text().await()
                        }
                    }.awaitAll()
                }
                expect(parallelBodies).toEqual(List(5) { "coalesced-3" })
                expect(upstream.calls.size).toBe(3)

                // WHATWG cache modes
                val noStore = cache.fetch("https://api.test/v", KNodeFetchRequestInit(cache = "no-store")).await()
                expect((noStore as FetchCacheResponseInfo).cacheStatus).toBe(FetchCacheStatus.BYPASS)
                expect(noStore.text().await()).toBe("body-identity-4")

                val reload = cache.fetch(
                    "https://api.test/v",
                    KNodeFetchRequestInit(cache = "reload", headers = mapOf("Accept-Encoding" to "gzip"))
                ).await()
                expect(reload.text().await()).toBe("body-gzip-5")

                val noCache = cache.fetch(
                    "https://api.test/v",
                    KNodeFetchRequestInit(cache = "no-cache", headers = mapOf("Accept-Encoding" to "gzip"))
                ).await()
                expect((noCache as FetchCacheResponseInfo).cacheStatus).toBe(FetchCacheStatus.REVALIDATED)
                expect(noCache.text().await()).toBe("body-gzip-6")

                nowMs += 120_000L
                val forceCache = cache.fetch(
                    "https://api.test/v",
                    KNodeFetchRequestInit(cache = "force-cache", headers = mapOf("Accept-Encoding" to "gzip"))
                ).await()
                expect((forceCache as FetchCacheResponseInfo).cacheStatus).toBe(FetchCacheStatus.STALE)
                expect(forceCache.text().await()).toBe("body-gzip-6")

                val oicHit = cache.fetch(
                    "https://api.test/v",
                    KNodeFetchRequestInit(cache = "only-if-cached", headers = mapOf("Accept-Encoding" to "gzip"))
                ).await()
                expect(oicHit.text().await()).toBe("body-gzip-6")

                var oicErrCode: String? = null
                try {
                    cache.fetch("https://api.test/missing", KNodeFetchRequestInit(cache = "only-if-cached")).await()
                } catch (err: KNodeException) {
                    oicErrCode = err.code
                }
                expect(oicErrCode).toBe("ERR_FETCH_ONLY_IF_CACHED")

                var badModeCode: String? = null
                try {
                    cache.fetch("https://api.test/v", KNodeFetchRequestInit(cache = "bogus")).await()
                } catch (err: KNodeException) {
                    badModeCode = err.code
                }
                expect(badModeCode).toBe("ERR_INVALID_ARG_VALUE")
            } finally {
                cache.close()
            }
        }

        it("supports stale-while-revalidate, stale-if-error, unsafe invalidation, LRU eviction, and non-sync error") {
            if (FetchCachePlatform.isBrowserHttpCacheManaged) return@it

            var nowMs = 1_700_000_000_000L
            var failUpstream = false
            var return503 = false
            val upstream = ScriptedFetchModule { idx, url, _ ->
                if (failUpstream) {
                    val loop = KNodeEventLoop.currentOrNull() ?: KNodeEventLoop.default
                    KNodePromise.reject(KNodeException("Upstream offline", code = "ECONNREFUSED"), loop)
                } else if (return503) {
                    makeTestResponse(url = url, status = 503, bodyText = "down")
                } else if (url.endsWith("/post")) {
                    makeTestResponse(
                        url = url,
                        status = 200,
                        headers = mapOf("Location" to "/swr"),
                        bodyText = "posted"
                    )
                } else {
                    makeTestResponse(
                        url = url,
                        headers = mapOf(
                            "Cache-Control" to "max-age=5, stale-while-revalidate=20, stale-if-error=60"
                        ),
                        bodyText = "ver-$idx"
                    )
                }
            }

            val cache = FetchCache(
                options = FetchCacheOptions(
                    store = MemoryFetchCacheStore(),
                    maxEntries = 2,
                    maxEntryBytes = 10L,
                    clock = { nowMs }
                ),
                upstream = upstream
            )
            try {
                // Prime /swr
                expect(cache.fetch("https://api.test/swr").await().text().await()).toBe("ver-1")

                // Within SWR window (age = 10s, max-age=5, swr=20)
                nowMs += 10_000L
                val swrResp = cache.fetch("https://api.test/swr").await()
                expect((swrResp as FetchCacheResponseInfo).cacheStatus).toBe(FetchCacheStatus.STALE)
                expect(swrResp.text().await()).toBe("ver-1")

                // Let background revalidation finish
                var settled = false
                for (attempt in 0 until 50) {
                    if (upstream.calls.size >= 2 && cache.stats.revalidations >= 1L) {
                        settled = true
                        break
                    }
                    delay(10)
                }
                expect(settled).toBe(true)
                val refreshed = cache.fetch("https://api.test/swr").await()
                expect((refreshed as FetchCacheResponseInfo).cacheStatus).toBe(FetchCacheStatus.HIT)
                expect(refreshed.text().await()).toBe("ver-2")

                // Past SWR window (age=30s > 5+20), within stale-if-error (30-5=25 <= 60)
                nowMs += 30_000L
                failUpstream = true
                val sieNet = cache.fetch("https://api.test/swr").await()
                expect((sieNet as FetchCacheResponseInfo).cacheStatus).toBe(FetchCacheStatus.STALE)
                expect(sieNet.text().await()).toBe("ver-2")

                failUpstream = false
                return503 = true
                val sie503 = cache.fetch("https://api.test/swr").await()
                expect((sie503 as FetchCacheResponseInfo).cacheStatus).toBe(FetchCacheStatus.STALE)
                expect(sie503.text().await()).toBe("ver-2")
                expect(cache.stats.staleIfErrorHits).toBe(2L)

                // Unsafe POST invalidates Location=/swr
                return503 = false
                cache.fetch("https://api.test/post", KNodeFetchRequestInit(method = "POST")).await().text().await()
                val afterPost = cache.fetch("https://api.test/swr").await()
                expect((afterPost as FetchCacheResponseInfo).cacheStatus).toBe(FetchCacheStatus.MISS)
                expect(afterPost.text().await()).toBe("ver-6")

                // LRU eviction with maxEntries = 2
                nowMs += 1_000L
                cache.fetch("https://api.test/a").await().text().await()
                nowMs += 1_000L
                cache.fetch("https://api.test/b").await().text().await()
                // /swr (older) should have been evicted
                expect(cache.stats.evictions >= 1L).toBe(true)
                expect(cache.peekFreshSync("https://api.test/swr")).toBeNull()
                expect(cache.peekFreshSync("https://api.test/a")).toBeNotNull()
                expect(cache.peekFreshSync("https://api.test/b")).toBeNotNull()

                // Non-sync store throws KNodeUnsupportedCapabilityException on peekFreshSync
                val nonSyncCache = FetchCache(FetchCacheOptions(store = NonSyncWrapperStore(MemoryFetchCacheStore())), upstream)
                expect { nonSyncCache.peekFreshSync("https://api.test/a") }
                    .toThrow(KNodeUnsupportedCapabilityException::class)
                nonSyncCache.close()
            } finally {
                cache.close()
            }
        }
    }
}
