package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeHttpRequestOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("HttpConformance")
val httpConformanceSpec = jestSuite("HttpConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("node:http edge cases mirrored from test-http-*.js") {
        it("exposes standard HTTP methods/statusCodes and serves chunked POST & GET requests") {
            val http = KNode.http
            expect(KNode.require(KNodeModuleId.HTTP.specifier)).toBe(http)
            expect(http.methods).toContain("GET")
            expect(http.methods).toContain("POST")
            expect(http.statusCodes[200]).toBe("OK")
            expect(http.statusCodes[404]).toBe("Not Found")

            if (ConformancePlatformSupport.isBrowserSandbox) {
                expect { http.createServer() }.toThrow(KNodeUnsupportedCapabilityException::class)
                return@it
            }

            val server = http.createServer { req, res ->
                val chunks = mutableListOf<String>()
                req.onData { buf -> chunks.add(buf.toString()) }
                req.onEnd {
                    res.statusCode = 201
                    res.setHeader("X-KNode-Method", req.method.orEmpty())
                    res.end(KNodeBuffer.from("${req.url}:${chunks.joinToString("")}"))
                }
            }

            var statusCode = 0
            var echoedHeader: String? = null
            var responseBody = ""

            ConformanceLoopHelper.runCallbacks { _, finish ->
                server.onError { err ->
                    server.close()
                    finish(err)
                }
                server.listen(0, "127.0.0.1") {
                    val port = server.address()!!.port
                    val req = http.request(
                        url = "http://127.0.0.1:$port/items?v=2",
                        options = KNodeHttpRequestOptions(method = "POST")
                    ) { resp ->
                        statusCode = resp.statusCode ?: 0
                        echoedHeader = resp.headers["x-knode-method"]
                        resp.onData { chunk -> responseBody += chunk.toString() }
                        resp.onEnd {
                            server.close()
                                .then { finish(null) }
                                .catchError { finish(it) }
                        }
                        resp.onError { err ->
                            server.close()
                            finish(err)
                        }
                    }
                    req.onError { err ->
                        server.close()
                        finish(err)
                    }
                    req.write("part1-")
                    req.end(KNodeBuffer.from("part2"))
                }
            }

            expect(statusCode).toBe(201)
            expect(echoedHeader).toBe("POST")
            expect(responseBody).toBe("/items?v=2:part1-part2")
        }
    }
}
