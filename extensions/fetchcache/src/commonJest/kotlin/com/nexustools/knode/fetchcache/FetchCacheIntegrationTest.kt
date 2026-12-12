package com.nexustools.knode.fetchcache

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.fetchcache.internal.FetchCachePlatform
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeFsRmOptions
import com.nexustools.knode.modules.crypto.KNodeCrypto
import com.nexustools.knode.modules.fs.KNodeFs
import com.nexustools.knode.modules.http.KNodeHttp
import com.nexustools.knode.modules.os.KNodeOs
import com.nexustools.knode.modules.path.KNodePath
import com.nexustools.knode.runtime.KNodeProcess
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout

@JestSuite("FetchCacheIntegration")
val fetchCacheIntegrationSuite = jestSuite("FetchCacheIntegration") {
    describe("Live KNodeHttp and FsFetchCacheStore integration") {
        it("handles live KNodeHttp ETag/304, coalescing, stale-while-revalidate, stale-if-error, and LRU eviction", timeoutMs = 30_000L) {
            if (FetchCachePlatform.isBrowserHttpCacheManaged) return@it
            FetchCacheTestBootstrap.ensureRuntimeInstalled()

            var hitsToServer = 0
            var nowMs = 1_700_000_000_000L
            var swrVersion = 1
            var failSwr = false

            val (baseUrl, server) = withTimeout(15_000L) {
                val srv = KNodeHttp.createServer { req, res ->
                    hitsToServer++
                    val path = req.url ?: "/"
                    when {
                        path == "/etag" -> {
                            val inm = req.headers["if-none-match"]
                            if (inm == "\"v1\"") {
                                res.writeHead(
                                    304,
                                    headers = mapOf(
                                        "ETag" to "\"v1\"",
                                        "Cache-Control" to "max-age=20",
                                        "X-Server-Revalidated" to "true"
                                    )
                                )
                                res.end()
                            } else {
                                val body = "etag-body-1".encodeToByteArray()
                                res.writeHead(
                                    200,
                                    headers = mapOf(
                                        "ETag" to "\"v1\"",
                                        "Cache-Control" to "max-age=5",
                                        "Content-Type" to "text/plain",
                                        "Content-Length" to body.size.toString()
                                    )
                                )
                                res.end(KNodeBuffer.wrap(body))
                            }
                        }
                        path == "/swr" -> {
                            if (failSwr) {
                                res.writeHead(503)
                                res.end(KNodeBuffer.from("unavailable"))
                            } else {
                                val body = "swr-$swrVersion".encodeToByteArray()
                                res.writeHead(
                                    200,
                                    headers = mapOf(
                                        "Cache-Control" to "max-age=5, stale-while-revalidate=20, stale-if-error=60",
                                        "Content-Length" to body.size.toString()
                                    )
                                )
                                res.end(KNodeBuffer.wrap(body))
                            }
                        }
                        path == "/coalesce" -> {
                            val body = "coalesced-live".encodeToByteArray()
                            res.writeHead(
                                200,
                                headers = mapOf(
                                    "Cache-Control" to "max-age=60",
                                    "Content-Length" to body.size.toString()
                                )
                            )
                            res.end(KNodeBuffer.wrap(body))
                        }
                        else -> {
                            res.writeHead(404)
                            res.end()
                        }
                    }
                }
                val portDeferred = CompletableDeferred<Int>()
                srv.listen(0, "127.0.0.1") {
                    portDeferred.complete(srv.address()!!.port)
                }
                val port = portDeferred.await()
                "http://127.0.0.1:$port" to srv
            }

            val cache = FetchCache(
                FetchCacheOptions(
                    store = MemoryFetchCacheStore(),
                    clock = { nowMs }
                ),
                upstream = FetchCacheTestBootstrap.upstreamFetch()
            )
            try {
                // Live 200 -> HIT -> expired 304 revalidation
                val r1 = cache.fetch("$baseUrl/etag").await()
                expect((r1 as FetchCacheResponseInfo).cacheStatus).toBe(FetchCacheStatus.MISS)
                expect(r1.text().await()).toBe("etag-body-1")
                expect(hitsToServer).toBe(1)

                nowMs += 2_000L
                val r2 = cache.fetch("$baseUrl/etag").await()
                expect((r2 as FetchCacheResponseInfo).cacheStatus).toBe(FetchCacheStatus.HIT)
                expect(r2.text().await()).toBe("etag-body-1")
                expect(hitsToServer).toBe(1)

                nowMs += 10_000L
                val r3 = cache.fetch("$baseUrl/etag").await()
                expect((r3 as FetchCacheResponseInfo).cacheStatus).toBe(FetchCacheStatus.REVALIDATED)
                expect(r3.headers.get("x-server-revalidated")).toBe("true")
                expect(r3.text().await()).toBe("etag-body-1")
                expect(hitsToServer).toBe(2)

                // Live SWR + stale-if-error 503 fallback
                expect(cache.fetch("$baseUrl/swr").await().text().await()).toBe("swr-1")
                swrVersion = 2
                nowMs += 10_000L
                val swrResp = cache.fetch("$baseUrl/swr").await()
                expect((swrResp as FetchCacheResponseInfo).cacheStatus).toBe(FetchCacheStatus.STALE)
                expect(swrResp.text().await()).toBe("swr-1")

                var swrDone = false
                for (attempt in 0 until 60) {
                    val snap = cache.peekFreshSync("$baseUrl/swr")
                    if (snap != null && snap.body.decodeToString() == "swr-2") {
                        swrDone = true
                        break
                    }
                    delay(15)
                }
                expect(swrDone).toBe(true)

                nowMs += 30_000L
                failSwr = true
                val sieResp = cache.fetch("$baseUrl/swr").await()
                expect((sieResp as FetchCacheResponseInfo).cacheStatus).toBe(FetchCacheStatus.STALE)
                expect(sieResp.text().await()).toBe("swr-2")

                // Live concurrent coalescing
                val beforeCoalesce = hitsToServer
                val parallel = coroutineScope {
                    (1..4).map {
                        async { cache.fetch("$baseUrl/coalesce").await().text().await() }
                    }.awaitAll()
                }
                expect(parallel).toEqual(List(4) { "coalesced-live" })
                expect(hitsToServer).toBe(beforeCoalesce + 1)
            } finally {
                cache.close()
                server.close().await()
            }
        }

        it("persists FsFetchCacheStore across instances, handles ETag 304, corrupt meta recovery, overflow, and LRU eviction", timeoutMs = 30_000L) {
            if (FetchCachePlatform.isBrowserHttpCacheManaged) return@it
            FetchCacheTestBootstrap.ensureRuntimeInstalled()
            if (!FetchCacheTestBootstrap.hasWorkingFileSystem()) return@it

            val tmpBase = KNodeOs.tmpdir()
            val pathMod = if (tmpBase.contains('\\') || (tmpBase.length >= 2 && tmpBase[1] == ':')) {
                KNodePath.win32
            } else {
                KNodePath.posix
            }
            val cacheDir = KNodeFs.mkdtempSync(
                "${tmpBase.trimEnd('/', '\\')}${pathMod.sep}knode-fetchcache-test-${KNodeProcess.pid}-"
            )

            try {
                var hitsToServer = 0
                var nowMs = 1_700_000_000_000L

                val (baseUrl, server) = withTimeout(15_000L) {
                    val srv = KNodeHttp.createServer { req, res ->
                        hitsToServer++
                        val path = req.url ?: "/"
                        when {
                            path == "/etag" -> {
                                val inm = req.headers["if-none-match"]
                                if (inm == "\"v1\"") {
                                    res.writeHead(
                                        304,
                                        headers = mapOf(
                                            "ETag" to "\"v1\"",
                                            "Cache-Control" to "max-age=20",
                                            "X-Server-Revalidated" to "true"
                                        )
                                    )
                                    res.end()
                                } else {
                                    val body = "etag-body-1".encodeToByteArray()
                                    res.writeHead(
                                        200,
                                        headers = mapOf(
                                            "ETag" to "\"v1\"",
                                            "Cache-Control" to "max-age=5",
                                            "Content-Type" to "text/plain",
                                            "Content-Length" to body.size.toString(),
                                            "Set-Cookie" to "session=dropme"
                                        )
                                    )
                                    res.end(KNodeBuffer.wrap(body))
                                }
                            }
                            path == "/big" -> {
                                val body = ByteArray(128) { 'B'.code.toByte() }
                                res.writeHead(
                                    200,
                                    headers = mapOf(
                                        "Cache-Control" to "max-age=60",
                                        "Content-Length" to body.size.toString()
                                    )
                                )
                                res.end(KNodeBuffer.wrap(body))
                            }
                            path.startsWith("/lru/") -> {
                                val body = ("item-${path.removePrefix("/lru/")}-1234567890").encodeToByteArray()
                                res.writeHead(
                                    200,
                                    headers = mapOf(
                                        "Cache-Control" to "max-age=60",
                                        "Content-Length" to body.size.toString()
                                    )
                                )
                                res.end(KNodeBuffer.wrap(body))
                            }
                            else -> {
                                res.writeHead(404)
                                res.end()
                            }
                        }
                    }
                    val portDeferred = CompletableDeferred<Int>()
                    srv.listen(0, "127.0.0.1") {
                        portDeferred.complete(srv.address()!!.port)
                    }
                    val port = portDeferred.await()
                    "http://127.0.0.1:$port" to srv
                }

                try {
                    val store1 = FsFetchCacheStore(cacheDir)
                    val cache1 = FetchCache(
                        FetchCacheOptions(
                            store = store1,
                            maxEntryBytes = 64L,
                            maxTotalBytes = 40L,
                            maxEntries = 2,
                            clock = { nowMs }
                        ),
                        upstream = FetchCacheTestBootstrap.upstreamFetch()
                    )
                    try {
                        // 1. Live HTTP 200 -> stored to disk
                        val r1 = cache1.fetch("$baseUrl/etag").await()
                        expect((r1 as FetchCacheResponseInfo).cacheStatus).toBe(FetchCacheStatus.MISS)
                        expect(r1.text().await()).toBe("etag-body-1")
                        expect(hitsToServer).toBe(1)

                        // 2. Fresh hit + synchronous peekFreshSync
                        nowMs += 2_000L
                        val snap = cache1.peekFreshSync("$baseUrl/etag")
                        expect(snap).toBeNotNull()
                        expect(snap!!.body.decodeToString()).toBe("etag-body-1")
                        expect(snap.headers.containsKey("set-cookie")).toBe(false)

                        val r2 = cache1.fetch("$baseUrl/etag").await()
                        expect((r2 as FetchCacheResponseInfo).cacheStatus).toBe(FetchCacheStatus.HIT)
                        expect(r2.text().await()).toBe("etag-body-1")
                        expect(hitsToServer).toBe(1)

                        // 3. Expire -> 304 Not Modified round-trip
                        nowMs += 10_000L
                        val r3 = cache1.fetch("$baseUrl/etag").await()
                        expect((r3 as FetchCacheResponseInfo).cacheStatus).toBe(FetchCacheStatus.REVALIDATED)
                        expect(r3.headers.get("x-server-revalidated")).toBe("true")
                        expect(r3.text().await()).toBe("etag-body-1")
                        expect(hitsToServer).toBe(2)

                        // 4. Persistence across a brand new FetchCache + FsFetchCacheStore instance
                        val cache2 = FetchCache(
                            FetchCacheOptions(
                                store = FsFetchCacheStore(cacheDir),
                                maxEntryBytes = 64L,
                                maxTotalBytes = 40L,
                                maxEntries = 2,
                                clock = { nowMs }
                            ),
                            upstream = FetchCacheTestBootstrap.upstreamFetch()
                        )
                        try {
                            val persistedSnap = cache2.peekFreshSync("$baseUrl/etag")
                            expect(persistedSnap).toBeNotNull()
                            expect(persistedSnap!!.body.decodeToString()).toBe("etag-body-1")

                            val r4 = cache2.fetch("$baseUrl/etag").await()
                            expect((r4 as FetchCacheResponseInfo).cacheStatus).toBe(FetchCacheStatus.HIT)
                            expect(r4.text().await()).toBe("etag-body-1")
                            expect(hitsToServer).toBe(2)

                            // 5. Corrupt metadata file -> logged, deleted, treated as miss
                            val pKey = FetchCachePolicy.primaryKey("GET", FetchCachePolicy.canonicalizeUrl("$baseUrl/etag"))
                            val pHash = KNodeCrypto.createHash("sha256").update(pKey, KNodeBufferEncoding.UTF8).digest(KNodeBufferEncoding.HEX)
                            val vHash = KNodeCrypto.createHash("sha256").update("", KNodeBufferEncoding.UTF8).digest(KNodeBufferEncoding.HEX)
                            val metaFile = pathMod.join(cacheDir, "v1", pHash, "$vHash.meta.json")
                            KNodeFs.writeTextFileSync(metaFile, "{corrupt-not-json", KNodeBufferEncoding.UTF8)

                            expect(cache2.peekFreshSync("$baseUrl/etag")).toBeNull()
                            val afterCorrupt = cache2.fetch("$baseUrl/etag").await()
                            expect((afterCorrupt as FetchCacheResponseInfo).cacheStatus).toBe(FetchCacheStatus.MISS)
                            expect(afterCorrupt.text().await()).toBe("etag-body-1")
                            expect(hitsToServer).toBe(3)

                            // 6. maxEntryBytes overflow: client still gets 128 bytes, not stored
                            val bigResp = cache2.fetch("$baseUrl/big").await()
                            expect(bigResp.bytes().await().length).toBe(128)
                            expect(cache2.peekFreshSync("$baseUrl/big")).toBeNull()

                            // 7. LRU eviction by maxTotalBytes (40 bytes)
                            nowMs += 1_000L
                            cache2.fetch("$baseUrl/lru/a").await().text().await()
                            nowMs += 1_000L
                            cache2.fetch("$baseUrl/lru/b").await().text().await()
                            expect(cache2.stats.evictions >= 1L).toBe(true)
                            expect(cache2.stats.bytesStored <= 40L).toBe(true)
                        } finally {
                            cache2.close()
                        }
                    } finally {
                        cache1.close()
                    }
                } finally {
                    server.close().await()
                }
            } finally {
                KNodeFs.rmSync(cacheDir, KNodeFsRmOptions(recursive = true, force = true))
            }
        }
    }
}
