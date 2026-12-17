package com.nexustools.knode.modules.http2

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeHttp2Constants
import com.nexustools.knode.model.KNodeHttp2ServerOptions
import com.nexustools.knode.model.KNodeHttp2SessionOptions
import com.nexustools.knode.model.KNodeHttp2Settings
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("KNodeHttp2")
val knodeHttp2Suite = jestSuite("KNodeHttp2") {
    describe("KNodeHttp2") {
        afterEach {
            KNodeModuleRegistry.clear()
        }

        it("http2UrlParserCoversIpv4Ipv6DefaultPortsAndErrors") {
            val p1 = Http2UrlParser.parse("http://example.com/path")
            expect(p1.scheme).toBe("http")
            expect(p1.host).toBe("example.com")
            expect(p1.port).toBe(80)
            expect(p1.authorityHeader).toBe("example.com")

            val p2 = Http2UrlParser.parse("https://user@[2001:db8::1]:8443/api")
            expect(p2.scheme).toBe("https")
            expect(p2.host).toBe("2001:db8::1")
            expect(p2.port).toBe(8443)
            expect(p2.authorityHeader).toBe("[2001:db8::1]:8443")

            expect { Http2UrlParser.parse("http://[2001:db8::1") }.toThrow(KNodeException::class)
            expect { Http2UrlParser.parse("http://host:bad/") }.toThrow(KNodeException::class)
            expect { Http2UrlParser.parse("http://:8080/") }.toThrow(KNodeException::class)
        }

        it("h2cServerMultiplexesConcurrentStreamsTrailersPingGoawayAndRstStream") {
            KNodeModuleRegistry.registerProvider(KNodeHttp2ModuleProvider)
            expect(KNode.http2).toBe(KNodeHttp2)
            expect(KNode.isModuleLoaded(KNodeModuleId.HTTP2)).toBe(true)

            if (!KNodeHttp2.isNativeBackend()) {
                expect { KNodeHttp2.createServer() }.toThrow(KNodeModuleNotEnabledException::class)
                expect { KNodeHttp2.connect("http://127.0.0.1:80") }.toThrow(KNodeModuleNotEnabledException::class)
                return@it
            }

            val server = KNodeHttp2.createServer { stream, headers ->
                val path = headers[KNodeHttp2Constants.HTTP2_HEADER_PATH] ?: "/"
                val chunks = mutableListOf<String>()
                stream.onData { buf -> chunks.add(buf.toString()) }
                stream.onEnd {
                    when (path) {
                        "/trailers" -> {
                            stream.respond(mapOf(":status" to "200"), endStream = false)
                            stream.write(KNodeBuffer.from("payload"))
                            stream.sendTrailers(mapOf("x-checksum" to "abc123"))
                        }
                        "/reset-me" -> {
                            stream.closeStream(8) // CANCEL
                        }
                        else -> {
                            stream.respond(
                                mapOf(
                                    ":status" to "200",
                                    "content-type" to "text/plain"
                                ),
                                endStream = false
                            )
                            stream.write(KNodeBuffer.from("h2:$path:${chunks.joinToString("")}"))
                            stream.end()
                        }
                    }
                }
            }

            val loop = KNodeEventLoop()
            var status1 = ""
            var status2 = ""
            var body1 = ""
            var body2 = ""
            var trailersBody = ""
            var trailerChecksum: String? = null
            var rstClosed = false
            var goawayCode = -1
            var pingRtt = -1L
            var remoteSettingsSeen = false
            var remaining = 5
            var failure: Throwable? = null

            loop.withCurrent {
                server.listen(0, "127.0.0.1") {
                    val port = server.address()!!.port
                    val client = KNodeHttp2.connect("http://127.0.0.1:$port") { sess ->
                        sess.settings(KNodeHttp2Settings(maxConcurrentStreams = 16))
                        (sess as Http2Session).on("remoteSettings") { remoteSettingsSeen = true }
                        sess.on("goaway") { args ->
                            goawayCode = (args.getOrNull(0) as? Int) ?: -1
                        }

                        fun checkDone() {
                            remaining--
                            if (remaining == 0) {
                                sess.goaway(0)
                                sess.close().then { server.close() }
                            }
                        }

                        sess.ping().then { rtt ->
                            pingRtt = rtt
                            checkDone()
                        }.catchError { err -> failure = err }

                        val s1 = sess.request(mapOf(":method" to "POST", ":path" to "/one"), endStream = false)
                        s1.onResponseHeaders { hdrs, _ -> status1 = hdrs[":status"].orEmpty() }
                        s1.onData { buf -> body1 += buf.toString() }
                        s1.onEnd { checkDone() }
                        s1.end(KNodeBuffer.from("alpha"))

                        val s2 = sess.request(mapOf(":method" to "GET", ":path" to "/two"), endStream = true)
                        s2.onResponseHeaders { hdrs, _ -> status2 = hdrs[":status"].orEmpty() }
                        s2.onData { buf -> body2 += buf.toString() }
                        s2.onEnd { checkDone() }

                        val s3 = sess.request(mapOf(":method" to "GET", ":path" to "/trailers"), endStream = true)
                        s3.onData { buf -> trailersBody += buf.toString() }
                        s3.onTrailers { tr -> trailerChecksum = tr["x-checksum"] }
                        s3.onEnd { checkDone() }

                        val s4 = sess.request(mapOf(":method" to "GET", ":path" to "/reset-me"), endStream = true)
                        s4.onClose {
                            rstClosed = true
                            checkDone()
                        }
                    }
                    client.onError { err ->
                        failure = err
                        server.close()
                    }
                }
                server.onError { err ->
                    failure = err
                    server.close()
                }
            }
            loop.run()

            failure?.let { throw it }
            expect(status1).toBe("200")
            expect(status2).toBe("200")
            expect(body1).toBe("h2:/one:alpha")
            expect(body2).toBe("h2:/two:")
            expect(trailersBody).toBe("payload")
            expect(trailerChecksum).toBe("abc123")
            expect(rstClosed).toBe(true)
            expect(pingRtt).toBeGreaterThanOrEqual(0L)
            expect(remoteSettingsSeen).toBe(true)
            expect(goawayCode >= 0 || server.isDisposed).toBe(true)
        }

        it("http2SessionHandlesClosedPingAndRefusedConnectionError") {
            KNodeModuleRegistry.registerProvider(KNodeHttp2ModuleProvider)
            if (!KNodeHttp2.isNativeBackend()) {
                expect { KNodeHttp2.createSecureServer(KNodeHttp2ServerOptions()) }
                    .toThrow(KNodeModuleNotEnabledException::class)
                return@it
            }

            val loop = KNodeEventLoop()
            var closedPingErr: Throwable? = null
            var connectErr: Throwable? = null
            loop.withCurrent {
                val probe = KNodeHttp2.createServer()
                probe.listen(0, "127.0.0.1") {
                    val unusedPort = probe.address()!!.port
                    probe.close().then {
                        val client = KNodeHttp2.connect("http://127.0.0.1:$unusedPort")
                        client.onError { err ->
                            connectErr = err
                            client.ping().catchError { pErr ->
                                closedPingErr = pErr
                                -1L
                            }
                        }
                    }
                }
            }
            loop.run()

            expect(connectErr).toBeNotNull()
            expect((closedPingErr as? KNodeException)?.code).toBe("ERR_HTTP2_SESSION_CLOSED")
        }

        it("http2SessionTracksOutboundFlowControlWindowsAndServerPush") {
            KNodeModuleRegistry.registerProvider(KNodeHttp2ModuleProvider)
            if (!KNodeHttp2.isNativeBackend()) return@it

            val payloadSize = 90_000
            val largePayload = ByteArray(payloadSize) { idx -> ('A'.code + (idx % 26)).toByte() }
            var serverReceivedSize = -1
            var pushDisabledErrCode: String? = null
            var pushedPath: String? = null
            var pushedBody = ""
            var mainBody = ""
            var withPushBody = ""
            var noPushBody = ""
            var failure: Throwable? = null

            val server = KNodeHttp2.createServer { stream, headers ->
                when (headers[":path"]) {
                    "/upload" -> {
                        var count = 0
                        stream.onData { buf -> count += buf.length }
                        stream.onEnd {
                            serverReceivedSize = count
                            stream.respond(mapOf(":status" to "200"))
                            stream.end(KNodeBuffer.from("len=$count"))
                        }
                    }
                    "/with-push" -> {
                        stream.pushStream(mapOf(":method" to "GET", ":path" to "/asset.txt")).then { promised ->
                            promised.respond(mapOf(":status" to "200"))
                            promised.end(KNodeBuffer.from("pushed-asset"))
                        }
                        stream.respond(mapOf(":status" to "200"))
                        stream.end(KNodeBuffer.from("main-ok"))
                    }
                }
            }

            val loop = KNodeEventLoop()
            var remaining = 3
            loop.withCurrent {
                server.listen(0, "127.0.0.1") {
                    val port = server.address()!!.port
                    // 1) Session with enablePush = true: 90KB upload > 65535 initial window + server push
                    val client = KNodeHttp2.connect("http://127.0.0.1:$port") { sess ->
                        fun doneOne() {
                            remaining--
                            if (remaining == 0) {
                                sess.close().then { server.close() }
                            }
                        }

                        (sess as Http2Session).on("push") { args ->
                            val pushed = args[0] as Http2Stream
                            @Suppress("UNCHECKED_CAST")
                            val hdrs = args[1] as Map<String, String>
                            pushedPath = hdrs[":path"]
                            pushed.onData { pushedBody += it.toString() }
                            pushed.onEnd { doneOne() }
                        }

                        val up = sess.request(mapOf(":method" to "POST", ":path" to "/upload"), endStream = false)
                        up.onData { mainBody += it.toString() }
                        up.onEnd { doneOne() }
                        up.end(KNodeBuffer.wrap(largePayload))

                        val mainReq = sess.request(mapOf(":method" to "GET", ":path" to "/with-push"), endStream = true)
                        mainReq.onData { withPushBody += it.toString() }
                        mainReq.onEnd { doneOne() }
                    }
                    client.onError { err -> failure = err; server.close() }
                }
                server.onError { err -> failure = err; server.close() }
            }
            loop.run()

            // Verify SETTINGS_ENABLE_PUSH = 0 blocks push stream creation cleanly on session
            val noPushLoop = KNodeEventLoop()
            val noPushServer = KNodeHttp2.createServer { stream, _ ->
                try {
                    stream.pushStream(mapOf(":method" to "GET", ":path" to "/disallowed"))
                } catch (err: KNodeException) {
                    pushDisabledErrCode = err.code
                }
                stream.respond(mapOf(":status" to "200"))
                stream.end(KNodeBuffer.from("ok"))
            }
            noPushLoop.withCurrent {
                noPushServer.listen(0, "127.0.0.1") {
                    val port = noPushServer.address()!!.port
                    val c2 = KNodeHttp2.connect(
                        "http://127.0.0.1:$port",
                        KNodeHttp2SessionOptions(
                            settings = KNodeHttp2Settings(enablePush = false)
                        )
                    ) { sess ->
                        val r = sess.request(mapOf(":method" to "GET", ":path" to "/"), endStream = true)
                        r.onData { noPushBody += it.toString() }
                        r.onEnd { sess.close().then { noPushServer.close() } }
                    }
                    c2.onError { err -> failure = err; noPushServer.close() }
                }
            }
            noPushLoop.run()

            failure?.let { throw it }
            expect(serverReceivedSize).toBe(payloadSize)
            expect(mainBody).toBe("len=$payloadSize")
            expect(withPushBody).toBe("main-ok")
            expect(pushedPath).toBe("/asset.txt")
            expect(pushedBody).toBe("pushed-asset")
            expect(pushDisabledErrCode).toBe("ERR_HTTP2_PUSH_DISABLED")
            expect(noPushBody).toBe("ok")
        }
    }
}
