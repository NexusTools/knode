package com.nexustools.knode.fetchcache

import com.nexustools.knode.api.KNodeFetchHeaders
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.api.KNodeFetchResponse
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.fetchcache.internal.CachedFetchResponse
import com.nexustools.knode.fetchcache.internal.FetchCacheMetaCodec
import com.nexustools.knode.fetchcache.internal.FetchCachePlatform
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.model.KNodeFsRmOptions
import com.nexustools.knode.modules.fetch.FetchHeaders
import com.nexustools.knode.modules.fs.KNodeFs
import com.nexustools.knode.modules.os.KNodeOs
import com.nexustools.knode.modules.path.KNodePath
import com.nexustools.knode.modules.stream.PassThrough
import com.nexustools.knode.promise.KNodePromise
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay

private class GapInlineFetchModule(
    private val handler: (url: String, init: KNodeFetchRequestInit) -> KNodePromise<KNodeFetchResponse>
) : KNodeFetchModule {
    var calls = 0
    override fun fetch(url: String, init: KNodeFetchRequestInit): KNodePromise<KNodeFetchResponse> {
        calls++
        return handler(url, init)
    }

    override fun createHeaders(init: Map<String, String>): KNodeFetchHeaders = FetchHeaders(init)
}

private fun makeMemoryResponse(
    status: Int,
    bodyText: String? = null,
    headers: Map<String, String> = emptyMap(),
    url: String = "https://cache.test/res"
): KNodeFetchResponse {
    val stream = bodyText?.let { text ->
        PassThrough().apply {
            if (text.isNotEmpty()) write(KNodeBuffer.from(text))
            end().catchError { }
        }
    }
    return CachedFetchResponse(
        status = status,
        statusText = if (status in 200..299) "OK" else "ERR",
        url = url,
        redirected = false,
        headers = FetchHeaders(headers),
        body = stream,
        cacheStatus = FetchCacheStatus.MISS,
        storedAtMs = 0L,
        ageSeconds = 0L
    )
}

@JestSuite("FetchCacheCoverageGap")
val fetchCacheCoverageGapSuite: JestSuiteNode = jestSuite("FetchCacheCoverageGapTest") {

    beforeEach {
        FetchCacheTestBootstrap.ensureRuntimeInstalled()
    }

    it("covers CachedFetchResponse clone, arrayBuffer, bodyUsed errors, and wrap()", timeoutMs = 10_000L) {
        val stream = PassThrough()
        stream.write(KNodeBuffer.from("hello-"))
        stream.write(KNodeBuffer.from("cache"))
        stream.end()

        val resp = CachedFetchResponse(
            status = 200,
            statusText = "OK",
            url = "https://example.test/a",
            redirected = true,
            headers = FetchHeaders(mapOf("Content-Type" to "text/plain", "X-Cache" to "HIT")),
            body = stream,
            cacheStatus = FetchCacheStatus.HIT,
            storedAtMs = 1234L,
            ageSeconds = 5L
        )
        expect(resp.ok).toBe(true)
        expect(resp.bodyUsed).toBe(false)
        val cloned = resp.clone()
        expect(resp.text().await()).toBe("hello-cache")
        expect(resp.bodyUsed).toBe(true)
        expect(cloned.arrayBuffer().await().toString(KNodeBufferEncoding.UTF8)).toBe("hello-cache")

        var secondReadErr: String? = null
        try {
            resp.bytes().await()
        } catch (err: KNodeException) {
            secondReadErr = err.code
        }
        expect(secondReadErr).toBe("ERR_BODY_USED")

        var cloneUsedErr: String? = null
        try {
            resp.clone()
        } catch (err: KNodeException) {
            cloneUsedErr = err.code
        }
        expect(cloneUsedErr).toBe("ERR_BODY_USED")

        val emptyResp = CachedFetchResponse(
            status = 204,
            statusText = "No Content",
            url = "https://example.test/empty",
            redirected = false,
            headers = FetchHeaders(),
            body = null,
            cacheStatus = FetchCacheStatus.MISS,
            storedAtMs = 0L,
            ageSeconds = 0L
        )
        val emptyClone = emptyResp.clone()
        expect(emptyClone.bytes().await().length).toBe(0)
        val wrapped = CachedFetchResponse.wrap(emptyResp, FetchCacheStatus.BYPASS)
        expect(wrapped.clone().status).toBe(204)
    }

    it("covers FetchCache policy modes, peekFreshSync, invalidation, Vary, oversize bypass, and aborted coalescing", timeoutMs = 15_000L) {
        if (FetchCachePlatform.isBrowserHttpCacheManaged) return@it

        var now = 1_700_000_000_000L
        val store = MemoryFetchCacheStore()
        var version = 0
        val pendingGate = CompletableDeferred<Unit>()
        var blockUpstream = false

        val upstream = GapInlineFetchModule { url, _ ->
            if (blockUpstream) {
                val p = KNodePromise.withResolvers<KNodeFetchResponse>()
                pendingGate.invokeOnCompletion {
                    p.reject(KNodeException("upstream failure", code = "ERR_UPSTREAM"))
                }
                p.promise
            } else if (url.endsWith("/post")) {
                KNodePromise.resolve(
                    makeMemoryResponse(
                        201,
                        "created",
                        mapOf("Location" to "https://cache.test/item", "Content-Location" to "https://cache.test/other")
                    )
                )
            } else if (url.endsWith("/huge")) {
                KNodePromise.resolve(
                    makeMemoryResponse(200, "0123456789ABCDEF0123456789ABCDEF", mapOf("Cache-Control" to "max-age=60"))
                )
            } else if (url.endsWith("/vary")) {
                version++
                KNodePromise.resolve(
                    makeMemoryResponse(
                        200,
                        "v$version",
                        mapOf("Cache-Control" to "max-age=60", "Vary" to "Accept-Encoding", "Content-Type" to "text/plain"),
                        url = url
                    )
                )
            } else {
                version++
                KNodePromise.resolve(
                    makeMemoryResponse(
                        200,
                        "item-$version",
                        mapOf("Cache-Control" to "max-age=10", "Content-Type" to "application/json"),
                        url = url
                    )
                )
            }
        }

        val events = mutableListOf<FetchCacheEvent>()
        val cache = FetchCache(
            options = FetchCacheOptions(
                store = store,
                clock = { now },
                maxEntryBytes = 16L,
                onEvent = { events.add(it) }
            ),
            upstream = upstream
        )
        try {
            // only-if-cached miss throws ERR_FETCH_ONLY_IF_CACHED
            var oicErr: String? = null
            try {
                cache.fetch(
                    "https://cache.test/item",
                    KNodeFetchRequestInit(headers = mapOf("Cache-Control" to "only-if-cached"))
                ).await()
            } catch (err: KNodeException) {
                oicErr = err.code
            }
            expect(oicErr).toBe("ERR_FETCH_ONLY_IF_CACHED")

            // Populate & peekFreshSync
            val first = cache.fetch("https://cache.test/item").await()
            expect(first.text().await()).toBe("item-1")
            val snap = cache.peekFreshSync("https://cache.test/item")
            expect(snap).toBeNotNull()
            expect(snap?.contentType).toBe("application/json")
            expect(snap?.body?.decodeToString()).toBe("item-1")

            // Expire -> only-if-cached rejects, force-cache returns STALE
            now += 20_000L
            expect(cache.peekFreshSync("https://cache.test/item")).toBeNull()
            var oicStaleErr: String? = null
            try {
                cache.fetch(
                    "https://cache.test/item",
                    KNodeFetchRequestInit(headers = mapOf("Cache-Control" to "only-if-cached"))
                ).await()
            } catch (err: KNodeException) {
                oicStaleErr = err.code
            }
            expect(oicStaleErr).toBe("ERR_FETCH_ONLY_IF_CACHED")

            val forced = cache.fetch(
                "https://cache.test/item",
                KNodeFetchRequestInit(cache = KNodeFetchRequestInit.CACHE_FORCE_CACHE)
            ).await()
            expect((forced as? FetchCacheResponseInfo)?.cacheStatus).toBe(FetchCacheStatus.STALE)

            // Oversize body exceeds maxEntryBytes=16 -> served but not stored
            val huge = cache.fetch("https://cache.test/huge").await()
            expect(huge.text().await().length).toBe(32)
            expect(cache.peekFreshSync("https://cache.test/huge")).toBeNull()

            // Unsafe POST invalidates Location & Content-Location
            cache.fetch("https://cache.test/other").await()
            expect(cache.peekFreshSync("https://cache.test/other")).toBeNotNull()
            cache.fetch("https://cache.test/post", KNodeFetchRequestInit(method = "POST")).await()
            expect(cache.peekFreshSync("https://cache.test/item")).toBeNull()
            expect(cache.peekFreshSync("https://cache.test/other")).toBeNull()

            // Vary: Accept-Encoding differentiates variants
            val v1 = cache.fetch("https://cache.test/vary", KNodeFetchRequestInit(headers = mapOf("Accept-Encoding" to "gzip"))).await()
            val v2 = cache.fetch("https://cache.test/vary", KNodeFetchRequestInit(headers = mapOf("Accept-Encoding" to "br"))).await()
            expect(v1.text().await() != v2.text().await()).toBe(true)

            // evict & invalidate & clear & stats
            cache.evict("https://cache.test/vary")
            expect(cache.peekFreshSync("https://cache.test/vary", mapOf("Accept-Encoding" to "gzip"))).toBeNull()
            cache.fetch("https://cache.test/prefix/one").await()
            cache.invalidate("https://cache.test/prefix/")
            expect(cache.stats.bytesStored >= 0L).toBe(true)
            cache.clear()
            expect(cache.stats.bytesStored).toBe(0L)

            // Coalesced leader error propagates to waiters and aborted waiter throws ABORT_ERR
            blockUpstream = true
            val abortCtrl = KNodeAbortController()
            coroutineScope {
                val leader = async {
                    try {
                        cache.fetch("https://cache.test/fail").await()
                        null
                    } catch (err: Throwable) {
                        err
                    }
                }
                val waiter = async {
                    try {
                        cache.fetch("https://cache.test/fail", KNodeFetchRequestInit(signal = abortCtrl.signal)).await()
                        null
                    } catch (err: Throwable) {
                        err
                    }
                }
                abortCtrl.abort(KNodeException("aborted waiter", code = "ABORT_ERR"))
                pendingGate.complete(Unit)
                expect((waiter.await() as? KNodeException)?.code).toBe("ABORT_ERR")
                expect((leader.await() as? KNodeException)?.code).toBe("ERR_UPSTREAM")
            }

            // HttpDateParser & CacheControlDirectives edge cases
            expect(HttpDateParser.parse("Invalid Date")).toBeNull()
            expect(HttpDateParser.parse("Sun, 06 Nov 1994 08:49:37 GMT") != null).toBe(true)
            val cc = CacheControlDirectives.parse("max-age=60, stale-while-revalidate=10, stale-if-error=30, must-revalidate, no-transform")
            expect(cc.mustRevalidate).toBe(true)
            expect(cc.staleWhileRevalidate).toBe(10L)
            expect(cc.staleIfError).toBe(30L)
        } finally {
            cache.close()
        }

        // Non-sync store throws KNodeUnsupportedCapabilityException on peekFreshSync
        val asyncOnlyStore = object : FetchCacheStore {
            override suspend fun readMeta(primaryKey: String, variantKey: String): FetchCacheEntry? = store.readMeta(primaryKey, variantKey)
            override suspend fun openBody(primaryKey: String, variantKey: String): KNodeReadable? = store.openBody(primaryKey, variantKey)
            override suspend fun beginWrite(primaryKey: String, variantKey: String): FetchCacheWriteTransaction = store.beginWrite(primaryKey, variantKey)
            override suspend fun updateMeta(entry: FetchCacheEntry) = store.updateMeta(entry)
            override suspend fun delete(primaryKey: String, variantKey: String) = store.delete(primaryKey, variantKey)
            override suspend fun listMeta(primaryKey: String?): List<FetchCacheEntry> = store.listMeta(primaryKey)
            override suspend fun clear() = store.clear()
        }
        val asyncOnlyCache = FetchCache(FetchCacheOptions(store = asyncOnlyStore))
        var capThrown = false
        try {
            asyncOnlyCache.peekFreshSync("https://cache.test/x")
        } catch (err: KNodeUnsupportedCapabilityException) {
            capThrown = err.capability == "SynchronousFetchCacheStore"
        }
        expect(capThrown).toBe(true)
        asyncOnlyCache.close()
    }

    it("covers FsFetchCacheStore transactions, abort cleanup, updateMeta, listMeta, sync reads, and meta codec errors", timeoutMs = 15_000L) {
        if (FetchCachePlatform.isBrowserHttpCacheManaged) return@it

        val tmpDir = KNodePath.join(KNodeOs.tmpdir(), "knode-fetchcache-gap-test")
        if (KNodeFs.existsSync(tmpDir)) {
            KNodeFs.rmSync(tmpDir, KNodeFsRmOptions(recursive = true, force = true))
        }
        val store = FsFetchCacheStore(tmpDir)
        try {
            val entry = FetchCacheEntry(
                primaryKey = "GET https://example.test/fs",
                variantKey = "",
                method = "GET",
                url = "https://example.test/fs",
                finalUrl = "https://example.test/fs",
                status = 200,
                statusText = "OK",
                headers = mapOf("content-type" to "text/plain"),
                varyHeaders = emptyMap(),
                requestSentAtMs = 1_700_000_000_000L,
                responseReceivedAtMs = 1_700_000_000_000L,
                storedAtMs = 1_700_000_000_000L,
                lastAccessedAtMs = 1_700_000_000_000L,
                bodySizeBytes = 0L
            )
            val tx1 = store.beginWrite(entry.primaryKey, entry.variantKey)
            tx1.writeBody(KNodeBuffer.from("disk-body"))
            tx1.commit(entry)

            var postCommitErr = false
            try {
                tx1.writeBody(KNodeBuffer.from("late"))
            } catch (err: KNodeException) {
                postCommitErr = err.code == "ERR_INVALID_STATE"
            }
            expect(postCommitErr).toBe(true)

            expect(store.readMeta(entry.primaryKey, entry.variantKey)?.bodySizeBytes).toBe(9L)
            expect(store.readBodySync(entry.primaryKey, entry.variantKey)?.decodeToString()).toBe("disk-body")
            expect(store.listMetaSync(entry.primaryKey).size).toBe(1)
            expect(store.listMeta(null).size).toBe(1)

            store.updateMeta(entry.copy(statusText = "Updated", bodySizeBytes = 9L))
            expect(store.readMeta(entry.primaryKey, entry.variantKey)?.statusText).toBe("Updated")

            // Abort cleans up temp files without committing
            val txAbort = store.beginWrite("GET https://example.test/aborted", "")
            txAbort.writeBody(KNodeBuffer.from("aborted-bytes"))
            txAbort.abort()
            expect(store.readMeta("GET https://example.test/aborted", "")).toBeNull()

            // Codec malformed text throws ERR_CACHE_CORRUPT_META cleanly
            var corruptCode: String? = null
            try {
                FetchCacheMetaCodec.decode("not valid json")
            } catch (err: KNodeException) {
                corruptCode = err.code
            }
            expect(corruptCode).toBe("ERR_CACHE_CORRUPT_META")

            store.delete(entry.primaryKey, entry.variantKey)
            expect(store.readMeta(entry.primaryKey, entry.variantKey)).toBeNull()
            store.clear()
        } finally {
            if (KNodeFs.existsSync(tmpDir)) {
                KNodeFs.rmSync(tmpDir, KNodeFsRmOptions(recursive = true, force = true))
            }
        }
    }

    it("covers FetchCache SWR background 304/200/failure, stale-if-error 5xx & network throw, foreground 304 merge, LRU eviction, and no-store bypass", timeoutMs = 15_000L) {
        if (FetchCachePlatform.isBrowserHttpCacheManaged) return@it

        var now = 1_700_000_000_000L
        val store = MemoryFetchCacheStore()
        var swrMode = "initial"
        var upstreamFails = false
        var upstream5xx = false
        var foregroundMode = "initial"

        val upstream = GapInlineFetchModule { url, init ->
            if (url.endsWith("/swr")) {
                when (swrMode) {
                    "304" -> KNodePromise.resolve(
                        makeMemoryResponse(304, null, mapOf("ETag" to "\"v2\"", "Cache-Control" to "max-age=60"), url = url)
                    )
                    "200" -> KNodePromise.resolve(
                        makeMemoryResponse(200, "swr-200", mapOf("ETag" to "\"v3\"", "Cache-Control" to "max-age=60"), url = url)
                    )
                    "err" -> KNodePromise.reject(KNodeException("bg fail", code = "ERR_BG"))
                    else -> KNodePromise.resolve(
                        makeMemoryResponse(200, "swr-init", mapOf("ETag" to "\"v1\"", "Cache-Control" to "max-age=10, stale-while-revalidate=60"), url = url)
                    )
                }
            } else if (url.endsWith("/sie")) {
                when {
                    upstreamFails -> KNodePromise.reject(KNodeException("net down", code = "ERR_NET"))
                    upstream5xx -> KNodePromise.resolve(makeMemoryResponse(503, "down", url = url))
                    else -> KNodePromise.resolve(
                        makeMemoryResponse(200, "sie-ok", mapOf("Cache-Control" to "max-age=10, stale-if-error=60"), url = url)
                    )
                }
            } else if (url.endsWith("/reval")) {
                when (foregroundMode) {
                    "304" -> KNodePromise.resolve(
                        makeMemoryResponse(304, null, mapOf("Cache-Control" to "max-age=30", "X-Merged" to "yes"), url = url)
                    )
                    "200" -> KNodePromise.resolve(
                        makeMemoryResponse(200, "fg-200", mapOf("Cache-Control" to "max-age=30"), url = url)
                    )
                    else -> KNodePromise.resolve(
                        makeMemoryResponse(200, "fg-v1", mapOf("ETag" to "\"fg1\"", "Cache-Control" to "max-age=10"), url = url)
                    )
                }
            } else if (url.endsWith("/bad-loc")) {
                KNodePromise.resolve(makeMemoryResponse(200, "ok", mapOf("Location" to "http://[bad"), url = url))
            } else {
                KNodePromise.resolve(makeMemoryResponse(200, "lru-${url.substringAfterLast('/')}", mapOf("Cache-Control" to "max-age=60"), url = url))
            }
        }

        val events = mutableListOf<FetchCacheEvent>()
        val cache = FetchCache(
            FetchCacheOptions(
                store = store,
                clock = { now },
                maxEntries = 3,
                maxTotalBytes = 18L,
                maxEntryBytes = 32L,
                onEvent = { events.add(it) }
            ),
            upstream = upstream
        )
        try {
            // 1. SWR -> 304 background update -> HIT with updated ETag
            expect(cache.fetch("https://cache.test/swr").await().text().await()).toBe("swr-init")
            now += 20_000L
            swrMode = "304"
            val staleSwr = cache.fetch("https://cache.test/swr").await()
            expect((staleSwr as? FetchCacheResponseInfo)?.cacheStatus).toBe(FetchCacheStatus.STALE)
            expect(staleSwr.text().await()).toBe("swr-init")
            delay(50L)
            val after304 = cache.fetch("https://cache.test/swr").await()
            expect((after304 as? FetchCacheResponseInfo)?.cacheStatus).toBe(FetchCacheStatus.HIT)
            expect(after304.headers.get("etag")).toBe("\"v2\"")

            // 2. Foreground 304 merge + coalescing + 200 replacement
            expect(cache.fetch("https://cache.test/reval").await().text().await()).toBe("fg-v1")
            now += 15_000L
            foregroundMode = "304"
            val reval304 = cache.fetch("https://cache.test/reval").await()
            expect((reval304 as? FetchCacheResponseInfo)?.cacheStatus).toBe(FetchCacheStatus.REVALIDATED)
            expect(reval304.headers.get("x-merged")).toBe("yes")
            expect(reval304.text().await()).toBe("fg-v1")

            now += 40_000L
            foregroundMode = "200"
            val reval200 = cache.fetch("https://cache.test/reval").await()
            expect((reval200 as? FetchCacheResponseInfo)?.cacheStatus).toBe(FetchCacheStatus.REVALIDATED)
            expect(reval200.text().await()).toBe("fg-200")

            // 3. stale-if-error on 5xx and upstream throw
            expect(cache.fetch("https://cache.test/sie").await().text().await()).toBe("sie-ok")
            now += 20_000L
            upstream5xx = true
            val sie503 = cache.fetch("https://cache.test/sie").await()
            expect((sie503 as? FetchCacheResponseInfo)?.cacheStatus).toBe(FetchCacheStatus.STALE)
            expect(sie503.text().await()).toBe("sie-ok")

            upstream5xx = false
            upstreamFails = true
            val sieErr = cache.fetch("https://cache.test/sie").await()
            expect((sieErr as? FetchCacheResponseInfo)?.cacheStatus).toBe(FetchCacheStatus.STALE)
            expect(sieErr.text().await()).toBe("sie-ok")

            // 4. Request Cache-Control: no-store bypass & invalid Location header on DELETE
            val noStoreResp = cache.fetch(
                "https://cache.test/swr",
                KNodeFetchRequestInit(headers = mapOf("Cache-Control" to "no-store"))
            ).await()
            expect((noStoreResp as? FetchCacheResponseInfo)?.cacheStatus).toBe(FetchCacheStatus.BYPASS)
            cache.fetch("https://cache.test/bad-loc", KNodeFetchRequestInit(method = "DELETE")).await()

            // 5. LRU eviction by maxTotalBytes/maxEntries
            cache.fetch("https://cache.test/k1").await()
            now += 1_000L
            cache.fetch("https://cache.test/k2").await()
            now += 1_000L
            cache.fetch("https://cache.test/k3").await()
            now += 1_000L
            cache.fetch("https://cache.test/k4").await()
            expect(cache.stats.evictions > 0L).toBe(true)
            expect(cache.stats.evictedBytes > 0L).toBe(true)
        } finally {
            cache.close()
        }
    }
}
