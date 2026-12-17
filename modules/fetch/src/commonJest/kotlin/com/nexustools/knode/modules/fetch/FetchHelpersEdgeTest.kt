package com.nexustools.knode.modules.fetch

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.modules.stream.Readable
import com.nexustools.knode.runtime.KNodeModuleId

@JestSuite("FetchHelpersEdge")
val fetchHelpersEdgeSuite = jestSuite("FetchHelpersEdge") {
    describe("FetchUrlResolver, FetchHeaders, FetchResponse, and KNodeFetchModuleProvider") {
        it("resolves URLs/redirects and validates errors in FetchUrlResolver") {
            expect(KNodeFetchModuleProvider.moduleId).toBe(KNodeModuleId.FETCH)
            expect(KNodeFetchModuleProvider.create()).toBe(KNodeFetch)

            val parsed = FetchUrlResolver.parse("https://example.com?q=1#frag")
            expect(parsed.scheme).toBe("https")
            expect(parsed.authority).toBe("example.com")
            expect(parsed.path).toBe("/?q=1")

            expect(FetchUrlResolver.parse("http://example.com#onlyfrag").path).toBe("/")
            expect(FetchUrlResolver.resolveRedirect("https://a.com/dir/page?k=1", "http://b.com/x"))
                .toBe("http://b.com/x")
            expect(FetchUrlResolver.resolveRedirect("https://a.com/dir/page", "//cdn.a.com/f"))
                .toBe("https://cdn.a.com/f")
            expect(FetchUrlResolver.resolveRedirect("https://a.com/dir/page", "/root"))
                .toBe("https://a.com/root")
            expect(FetchUrlResolver.resolveRedirect("https://a.com/dir/page?x=1", "?y=2"))
                .toBe("https://a.com/dir/page?y=2")
            expect(FetchUrlResolver.resolveRedirect("https://a.com/dir/page", "next"))
                .toBe("https://a.com/dir/next")

            expect { FetchUrlResolver.parse("no-scheme") }.toThrow(KNodeException::class)
            expect { FetchUrlResolver.parse("ftp://host/file") }.toThrow(KNodeException::class)
            expect { FetchUrlResolver.parse("http:///empty") }.toThrow(KNodeException::class)
        }

        it("covers FetchHeaders and FetchResponse clone/bodyUsed/arrayBuffer/null-body edge cases") {
            val headers = FetchHeaders(mapOf("X-A" to " 1 ", "x-a" to "2"))
            expect(headers.get("X-A")).toBe("1, 2")
            expect(headers.has("x-a")).toBe(true)
            expect(headers.keys()).toEqual(listOf("x-a"))
            expect(headers.values()).toEqual(listOf("1, 2"))
            headers.set("X-A", "3")
            expect(headers.get("x-a")).toBe("3")
            headers.delete("X-A")
            expect(headers.has("x-a")).toBe(false)

            // Empty / null body clone & arrayBuffer
            val emptyResp = FetchResponse(204, "No Content", "http://x/", false, headers, null)
            expect(emptyResp.ok).toBe(true)
            expect(emptyResp.body).toBeNull()
            expect(emptyResp.bodyUsed).toBe(false)
            val emptyClone = emptyResp.clone()
            expect(emptyClone.arrayBuffer().await().length).toBe(0)
            expect(emptyResp.bytes().await().length).toBe(0)
            expect(emptyResp.bodyUsed).toBe(true)
            expect.suspending { emptyResp.text().await() }.rejects.toThrow()
            expect { emptyResp.clone() }.toThrow(KNodeException::class)

            // Streaming body clone() teed across both branches
            val src = Readable()
            src.push(KNodeBuffer.from("hello "))
            src.push(KNodeBuffer.from("fetch"))
            src.push(null)
            val streamed = FetchResponse(500, "Err", "http://x/", true, headers, src)
            expect(streamed.ok).toBe(false)
            expect(streamed.redirected).toBe(true)
            val cloned = streamed.clone()
            expect(streamed.text().await()).toBe("hello fetch")
            expect(cloned.text().await()).toBe("hello fetch")

            // Already-ended body clone
            val endedSrc = Readable()
            endedSrc.push(null)
            endedSrc.readAll().await()
            val endedResp = FetchResponse(200, "OK", "http://x/", false, headers, endedSrc)
            expect(endedResp.clone().bytes().await().length).toBe(0)

            // KNodeFetch immediate error validation paths (invalid cache, only-if-cached, pre-aborted signal, invalid URL)
            if (KNodeFetch.isNativeBackend()) {
                val loop = KNodeEventLoop()
                val preAbort = KNodeAbortController().apply { abort(KNodeException("fetch-pre-abort", code = "ABORT_ERR")) }
                var cacheErr: Throwable? = null
                var onlyCachedErr: Throwable? = null
                var abortErr: Throwable? = null
                var urlErr: Throwable? = null
                loop.withCurrent {
                    KNodeFetch.fetch("http://127.0.0.1/", KNodeFetchRequestInit(cache = "invalid-cache-mode"))
                        .catchError { err -> cacheErr = err; emptyResp }
                    KNodeFetch.fetch("http://127.0.0.1/", KNodeFetchRequestInit(cache = KNodeFetchRequestInit.CACHE_ONLY_IF_CACHED))
                        .catchError { err -> onlyCachedErr = err; emptyResp }
                    KNodeFetch.fetch("http://127.0.0.1/", KNodeFetchRequestInit(signal = preAbort.signal))
                        .catchError { err -> abortErr = err; emptyResp }
                    KNodeFetch.fetch("not-a-valid-url")
                        .catchError { err -> urlErr = err; emptyResp }
                }
                loop.run()
                expect(cacheErr).toBeNotNull()
                expect((onlyCachedErr as? KNodeException)?.code).toBe("ERR_FETCH_ONLY_IF_CACHED")
                expect(abortErr).toBeNotNull()
                expect(urlErr).toBeNotNull()
            }

            // Additional FetchHeaders & FetchUrlResolver branches
            headers.append("X-Multi", "a")
            headers.append("x-multi", "b")
            expect(headers.get("X-Multi")).toBe("a, b")
            expect(headers.entries().any { it.first == "x-multi" && it.second == "a, b" }).toBe(true)
            expect(FetchUrlResolver.resolveRedirect("https://a.com/dir/page?x=1", "")).toBe("https://a.com/dir/page?x=1")
            expect(FetchUrlResolver.resolveRedirect("https://a.com/dir/page", "#frag")).toBe("https://a.com/dir/page#frag")
            expect(FetchUrlResolver.resolveRedirect("https://a.com/dir/sub/p", "../up")).toBe("https://a.com/dir/up")
        }
    }
}
