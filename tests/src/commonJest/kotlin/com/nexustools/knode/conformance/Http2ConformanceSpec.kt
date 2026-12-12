package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeHttp2Constants
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("Http2Conformance")
val http2ConformanceSpec = jestSuite("Http2Conformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("node:http2 edge cases mirrored from test-http2-*.js") {
        it("multiplexes concurrent h2c streams and handles session ping") {
            val http2 = KNode.http2
            expect(KNode.require(KNodeModuleId.HTTP2.specifier)).toBe(http2)
            expect(http2.constants.HTTP2_HEADER_STATUS).toBe(":status")
            expect(http2.constants.HTTP2_HEADER_PATH).toBe(":path")

            if (ConformancePlatformSupport.isBrowserSandbox) {
                expect { http2.createServer() }.toThrow(KNodeUnsupportedCapabilityException::class)
                return@it
            }

            val server = http2.createServer { stream, headers ->
                val reqPath = headers[KNodeHttp2Constants.HTTP2_HEADER_PATH] ?: "/"
                val body = mutableListOf<String>()
                stream.onData { buf -> body.add(buf.toString()) }
                stream.onEnd {
                    stream.respond(
                        mapOf(":status" to "200", "content-type" to "text/plain"),
                        endStream = false
                    )
                    stream.write(KNodeBuffer.from("ok:$reqPath:${body.joinToString("")}"))
                    stream.end()
                }
            }

            var status1 = ""
            var status2 = ""
            var body1 = ""
            var body2 = ""
            var pingRtt = -1L

            ConformanceLoopHelper.runCallbacks { _, finish ->
                server.onError { err ->
                    server.close()
                    finish(err)
                }
                server.listen(0, "127.0.0.1") {
                    val port = server.address()!!.port
                    var remaining = 3
                    val client = http2.connect("http://127.0.0.1:$port") { sess ->
                        fun stepDone() {
                            remaining--
                            if (remaining == 0) {
                                sess.close()
                                    .thenCompose { server.close() }
                                    .then { finish(null) }
                                    .catchError { finish(it) }
                            }
                        }

                        sess.ping().then { rtt ->
                            pingRtt = rtt
                            stepDone()
                        }.catchError { finish(it) }

                        val s1 = sess.request(mapOf(":method" to "POST", ":path" to "/a"), endStream = false)
                        s1.onResponseHeaders { hdrs, _ -> status1 = hdrs[":status"].orEmpty() }
                        s1.onData { chunk -> body1 += chunk.toString() }
                        s1.onEnd { stepDone() }
                        s1.end(KNodeBuffer.from("one"))

                        val s2 = sess.request(mapOf(":method" to "GET", ":path" to "/b"), endStream = true)
                        s2.onResponseHeaders { hdrs, _ -> status2 = hdrs[":status"].orEmpty() }
                        s2.onData { chunk -> body2 += chunk.toString() }
                        s2.onEnd { stepDone() }
                    }
                    client.onError { err ->
                        server.close()
                        finish(err)
                    }
                }
            }

            expect(status1).toBe("200")
            expect(status2).toBe("200")
            expect(body1).toBe("ok:/a:one")
            expect(body2).toBe("ok:/b:")
            expect(pingRtt).toBeGreaterThanOrEqual(0L)
        }
    }
}
