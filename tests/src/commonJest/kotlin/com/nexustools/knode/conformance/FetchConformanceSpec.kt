package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("FetchConformance")
val fetchConformanceSpec = jestSuite("FetchConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("node:fetch Headers, redirects, body clone, and abort semantics") {
        it("implements case-insensitive WHATWG Headers operations") {
            val fetchMod = KNode.fetch
            expect(KNode.require(KNodeModuleId.FETCH.specifier)).toBe(fetchMod)

            val headers = fetchMod.createHeaders(
                mapOf("Content-Type" to "application/json", "X-Custom" to "one")
            )
            expect(headers.has("content-type")).toBe(true)
            expect(headers.get("CONTENT-TYPE")).toBe("application/json")
            headers.append("x-custom", "two")
            expect(headers.get("X-Custom")).toBe("one, two")
            headers.set("X-Custom", "reset")
            expect(headers.get("x-custom")).toBe("reset")
            expect(headers.keys()).toContain("x-custom")
            headers.delete("X-Custom")
            expect(headers.has("x-custom")).toBe(false)
        }

        it("fetches over local HTTP with redirect follow/error, clone(), and abort signal") {
            val fetchMod = KNode.fetch
            val abortController = KNodeAbortController()
            abortController.abort()
            expect.suspending {
                ConformanceLoopHelper.awaitPromise {
                    fetchMod.fetch("http://127.0.0.1:1/aborted", KNodeFetchRequestInit(signal = abortController.signal))
                }
            }.rejects.toThrow()

            if (ConformancePlatformSupport.isBrowserSandbox) {
                return@it
            }

            val server = KNode.http.createServer { req, res ->
                when (req.url) {
                    "/redirect" -> {
                        res.statusCode = 302
                        res.setHeader("Location", "/final")
                        res.end()
                    }
                    "/final" -> {
                        res.statusCode = 200
                        res.setHeader("X-Served", "knode-fetch")
                        res.end(KNodeBuffer.from("hello-fetch"))
                    }
                    else -> {
                        res.statusCode = 404
                        res.end(KNodeBuffer.from("missing"))
                    }
                }
            }

            var port = 0
            try {
                ConformanceLoopHelper.runCallbacks { _, finish ->
                    server.onError { finish(it) }
                    server.listen(0, "127.0.0.1") {
                        port = server.address()!!.port
                        finish(null)
                    }
                }

                val resp = ConformanceLoopHelper.awaitPromise {
                    fetchMod.fetch("http://127.0.0.1:$port/redirect", KNodeFetchRequestInit(method = "GET"))
                }
                expect(resp.status).toBe(200)
                expect(resp.ok).toBe(true)
                expect(resp.redirected).toBe(true)
                expect(resp.headers.get("x-served")).toBe("knode-fetch")

                val cloned = resp.clone()
                val textA = ConformanceLoopHelper.awaitPromise { resp.text() }
                val textB = ConformanceLoopHelper.awaitPromise { cloned.text() }
                expect(textA).toBe("hello-fetch")
                expect(textB).toBe("hello-fetch")
                expect(resp.bodyUsed).toBe(true)

                expect.suspending {
                    ConformanceLoopHelper.awaitPromise {
                        fetchMod.fetch("http://127.0.0.1:$port/redirect", KNodeFetchRequestInit(redirect = "error"))
                    }
                }.rejects.toThrow()
            } finally {
                ConformanceLoopHelper.awaitPromise { server.close() }
            }
        }
    }
}
