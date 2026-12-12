package com.nexustools.knode.fetchcache

import com.nexustools.knode.api.KNodeFetchHeaders
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.api.KNodeFetchResponse
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.fetchcache.internal.FetchCachePlatform
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.modules.fetch.FetchHeaders
import com.nexustools.knode.modules.stream.KNodeStream
import com.nexustools.knode.promise.KNodePromise

@JestSuite("FetchCacheWeb")
val fetchCacheWebSuite = jestSuite("FetchCacheWeb") {
    describe("FetchCache browser passthrough vs NodeJS") {
        it("delegates straight to upstream and skips store on browser targets") {
            if (!FetchCachePlatform.isBrowserHttpCacheManaged) {
                expect(FetchCachePlatform.isBrowserHttpCacheManaged).toBe(false)
                return@it
            }

            val observed = mutableListOf<Pair<String, String>>()
            val upstream = object : KNodeFetchModule {
                override fun fetch(url: String, init: KNodeFetchRequestInit): KNodePromise<KNodeFetchResponse> {
                    observed.add(url to init.cache)
                    val loop = KNodeEventLoop.currentOrNull() ?: KNodeEventLoop.default
                    val bodyStream: KNodeReadable = KNodeStream.readableFromBytes("browser-ok".encodeToByteArray())
                    val resp = object : KNodeFetchResponse {
                        override val status: Int = 200
                        override val statusText: String = "OK"
                        override val ok: Boolean = true
                        override val url: String = url
                        override val redirected: Boolean = false
                        override val headers: KNodeFetchHeaders = FetchHeaders(mapOf("Cache-Control" to "max-age=3600"))
                        override val body: KNodeReadable = bodyStream
                        override val bodyUsed: Boolean = false
                        override fun arrayBuffer(): KNodePromise<KNodeBuffer> = bytes()
                        override fun bytes(): KNodePromise<KNodeBuffer> = bodyStream.readAll()
                        override fun text(): KNodePromise<String> = bytes().then { it.toString() }
                        override fun clone(): KNodeFetchResponse = this
                    }
                    return KNodePromise.resolve(resp, loop)
                }

                override fun createHeaders(init: Map<String, String>): KNodeFetchHeaders = FetchHeaders(init)
            }

            val store = MemoryFetchCacheStore()
            val cache = FetchCache(FetchCacheOptions(store = store), upstream)
            try {
                val r1 = cache.fetch("https://example.com/app.json", KNodeFetchRequestInit(cache = "no-cache")).await()
                val r2 = cache.fetch("https://example.com/app.json", KNodeFetchRequestInit(cache = "force-cache")).await()

                expect((r1 as FetchCacheResponseInfo).cacheStatus).toBe(FetchCacheStatus.BYPASS)
                expect((r2 as FetchCacheResponseInfo).cacheStatus).toBe(FetchCacheStatus.BYPASS)
                expect(r1.text().await()).toBe("browser-ok")
                expect(r2.text().await()).toBe("browser-ok")
                expect(observed).toEqual(
                    listOf(
                        "https://example.com/app.json" to "no-cache",
                        "https://example.com/app.json" to "force-cache"
                    )
                )
                expect(store.listMeta(null).isEmpty()).toBe(true)
                expect(cache.peekFreshSync("https://example.com/app.json")).toBeNull()
                cache.evict("https://example.com/app.json")
                cache.clear()
            } finally {
                cache.close()
            }
        }
    }
}
