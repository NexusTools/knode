package com.nexustools.knode.modules.http

import com.nexustools.knode.KNode
import com.nexustools.knode.api.KNodeHttpClientRequest
import com.nexustools.knode.api.KNodeHttpServer
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeHttpRequestOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("KNodeHttp")
val knodeHttpSuite = jestSuite("KNodeHttp") {
    describe("KNodeHttp") {
        afterEach {
            KNodeModuleRegistry.clear()
        }

        it("httpUrlParserAndIncomingMessageHeaderAccumulationWork") {
            val p1 = HttpUrlParser.parse("http://example.com:80/a/b?x=1")
            expect(p1.scheme).toBe("http")
            expect(p1.host).toBe("example.com")
            expect(p1.port).toBe(80)
            expect(p1.hostHeader).toBe("example.com")
            expect(p1.targetPath).toBe("/a/b?x=1")

            val p2 = HttpUrlParser.parse("https://user:pass@[2001:db8::1]:8443?q=2")
            expect(p2.scheme).toBe("https")
            expect(p2.host).toBe("2001:db8::1")
            expect(p2.port).toBe(8443)
            expect(p2.hostHeader).toBe("[2001:db8::1]:8443")
            expect(p2.targetPath).toBe("/?q=2")

            val p3 = HttpUrlParser.parse("localhost:8080", defaultPort = 80)
            expect(p3.host).toBe("localhost")
            expect(p3.port).toBe(8080)
            expect(p3.targetPath).toBe("/")

            expect { HttpUrlParser.parse("http://[2001:db8::1") }.toThrow(KNodeException::class)
            expect { HttpUrlParser.parse("http://example.com:notaport/") }.toThrow(KNodeException::class)
            expect { HttpUrlParser.parse("http://:8080/") }.toThrow(KNodeException::class)

            val msg = HttpIncomingMessage(
                httpVersion = "1.1",
                headerPairs = listOf(
                    "X-Dup" to "one",
                    "x-dup" to "two",
                    "Set-Cookie" to "a=1",
                    "set-cookie" to "b=2"
                ),
                method = "GET",
                url = "/test",
                statusCode = null,
                statusMessage = null
            )
            expect(msg.headers["x-dup"]).toBe("one, two")
            expect(msg.headers["set-cookie"]).toBe("a=1\nb=2")
            expect(msg.rawHeaders.size).toBe(8)
            expect(msg.complete).toBe(false)
            msg.markComplete()
            expect(msg.complete).toBe(true)
        }

        it("loopbackHttpServerHandlesGetChunkedPostHead204AndHeadersSentErrors") {
            KNodeModuleRegistry.registerProvider(KNodeHttpModuleProvider)
            expect(KNode.http).toBe(KNodeHttp)
            expect(KNode.isModuleLoaded(KNodeModuleId.HTTP)).toBe(true)

            if (!KNodeHttp.isNativeBackend()) {
                expect { KNodeHttp.createServer() }.toThrow(KNodeModuleNotEnabledException::class)
                expect { KNodeHttp.request("http://127.0.0.1:80/") }.toThrow(KNodeModuleNotEnabledException::class)
                return@it
            }

            expect(KNodeHttp.statusCodes[200]).toBe("OK")
            expect(KNodeHttp.methods).toContain("POST")

            var headersSentErr: Throwable? = null
            val server = KNodeHttp.createServer { req, res ->
                val reqChunks = mutableListOf<String>()
                req.onData { chunk -> reqChunks.add(chunk.toString()) }
                req.onEnd {
                    when (req.url) {
                        "/no-content" -> {
                            res.writeHead(204, headers = mapOf("X-Empty" to "true"))
                            res.end()
                        }
                        "/headers-sent-check" -> {
                            res.setHeader("X-Temp", "drop-me")
                            expect(res.getHeader("x-temp")).toBe("drop-me")
                            res.removeHeader("X-Temp")
                            expect(res.getHeader("x-temp")).toBeNull()
                            res.statusCode = 200
                            res.statusMessage = "CustomOK"
                            res.write(KNodeBuffer.from("part1-"))
                            expect(res.headersSent).toBe(true)
                            try {
                                res.setHeader("X-Late", "1")
                            } catch (err: KNodeException) {
                                headersSentErr = err
                            }
                            expect { res.removeHeader("X-Late") }.toThrow(KNodeException::class)
                            expect { res.statusCode = 500 }.toThrow(KNodeException::class)
                            expect { res.statusMessage = "Nope" }.toThrow(KNodeException::class)
                            expect { res.writeHead(500) }.toThrow(KNodeException::class)
                            res.end(KNodeBuffer.from("part2"))
                        }
                        else -> {
                            val payload = reqChunks.joinToString("")
                            res.statusCode = 201
                            res.setHeader("X-Echo-Method", req.method ?: "")
                            res.end(KNodeBuffer.from("${req.url}:$payload"))
                        }
                    }
                }
            }

            val loop = KNodeEventLoop()
            var status = 0
            var headerVal: String? = null
            var bodyText = ""
            var status204 = 0
            var body204 = ""
            var headStatus = 0
            var headBody = ""
            var lateBody = ""
            var lateMsg = ""
            var remaining = 4
            var failure: Throwable? = null

            loop.withCurrent {
                server.listen(0, "127.0.0.1") {
                    val port = server.address()!!.port
                    fun doneOne() {
                        remaining--
                        if (remaining == 0) {
                            server.close()
                        }
                    }

                    // 1. Chunked POST
                    val req = KNodeHttp.request(
                        url = "http://127.0.0.1:$port/api/items?q=1",
                        options = KNodeHttpRequestOptions(method = "POST")
                    ) { resp ->
                        status = resp.statusCode ?: 0
                        headerVal = resp.headers["x-echo-method"]
                        resp.onData { buf -> bodyText += buf.toString() }
                        resp.onEnd { doneOne() }
                        resp.onError { err -> failure = err; server.close() }
                    }
                    req.setHeader("X-Temp-Req", "val")
                    expect(req.getHeader("x-temp-req")).toBe("val")
                    req.removeHeader("X-Temp-Req")
                    expect(req.getHeader("x-temp-req")).toBeNull()
                    req.onError { err -> failure = err; server.close() }
                    req.write("hello-")
                    expect { req.setHeader("X-Late", "1") }.toThrow(KNodeException::class)
                    expect { req.removeHeader("Host") }.toThrow(KNodeException::class)
                    req.end(KNodeBuffer.from("http"))

                    // 2. 204 No Content via KNodeHttp.get
                    KNodeHttp.get("http://127.0.0.1:$port/no-content") { resp ->
                        status204 = resp.statusCode ?: 0
                        resp.onData { body204 += it.toString() }
                        resp.onEnd { doneOne() }
                    }.onError { err -> failure = err; server.close() }

                    // 3. HEAD request
                    KNodeHttp.request(
                        url = "http://127.0.0.1:$port/head-test",
                        options = KNodeHttpRequestOptions(method = "HEAD")
                    ) { resp ->
                        headStatus = resp.statusCode ?: 0
                        resp.onData { headBody += it.toString() }
                        resp.onEnd { doneOne() }
                    }.also {
                        it.onError { err -> failure = err; server.close() }
                        it.end()
                    }

                    // 4. Headers-sent mutations check
                    KNodeHttp.get("http://127.0.0.1:$port/headers-sent-check") { resp ->
                        lateMsg = resp.statusMessage.orEmpty()
                        resp.onData { lateBody += it.toString() }
                        resp.onEnd { doneOne() }
                    }.onError { err -> failure = err; server.close() }
                }
                server.onError { err ->
                    failure = err
                    server.close()
                }
            }
            loop.run()

            failure?.let { throw it }
            expect(status).toBe(201)
            expect(headerVal).toBe("POST")
            expect(bodyText).toBe("/api/items?q=1:hello-http")
            expect(status204).toBe(204)
            expect(body204).toBe("")
            expect(headStatus).toBe(201)
            expect(headBody).toBe("")
            expect(lateMsg).toBe("CustomOK")
            expect(lateBody).toBe("part1-part2")
            expect((headersSentErr as? KNodeException)?.code).toBe("ERR_HTTP_HEADERS_SENT")
        }

        it("httpClientRequestHandlesAbortSignalTimeoutAndConnectionRefused") {
            KNodeModuleRegistry.registerProvider(KNodeHttpModuleProvider)
            if (!KNodeHttp.isNativeBackend()) {
                expect { KNodeHttp.get("http://127.0.0.1:80/") }.toThrow(KNodeModuleNotEnabledException::class)
                return@it
            }

            val loop = KNodeEventLoop()
            var preAbortedErr: Throwable? = null
            var timeoutFired = false
            var refusedErr: Throwable? = null

            loop.withCurrent {
                // 1. Pre-aborted AbortSignal
                val ctrl = KNodeAbortController()
                ctrl.abort(KNodeException("client-aborted", code = "ABORT_ERR"))
                val abortedReq = KNodeHttp.request(
                    url = "http://127.0.0.1:1/never",
                    options = KNodeHttpRequestOptions(signal = ctrl.signal)
                )
                abortedReq.onError { preAbortedErr = it }
                abortedReq.end().then(onFulfilled = {}, onRejected = {})

                // 2. Request timeout callback (keep loop alive until the unref'd request timer fires)
                loop.addRef()
                val timeoutReq = KNodeHttp.request("http://127.0.0.1:1/timeout")
                timeoutReq.onError { /* ignore connection error */ }
                timeoutReq.setTimeout(5L) {
                    timeoutFired = true
                    timeoutReq.abort()
                    loop.removeRef()
                }

                // 3. Connection refused against closed ephemeral port
                val probe = KNodeHttp.createServer()
                probe.listen(0, "127.0.0.1") {
                    val unusedPort = probe.address()!!.port
                    probe.close().then {
                        val req = KNodeHttp.get("http://127.0.0.1:$unusedPort/refused")
                        req.onError { refusedErr = it }
                    }
                }
            }
            loop.run()

            expect(preAbortedErr).toBeNotNull()
            expect(timeoutFired).toBe(true)
            expect(refusedErr).toBeNotNull()
        }

        it("explicitTransferEncodingChunkedFramesBinaryBodyAndPropagatesClientDisconnect") {
            KNodeModuleRegistry.registerProvider(KNodeHttpModuleProvider)
            KNodeModuleRegistry.registerProvider(com.nexustools.knode.modules.net.KNodeNetModuleProvider)
            if (!KNodeHttp.isNativeBackend()) {
                return@it
            }

            val mp4FtypPrefix = byteArrayOf(
                0x00, 0x00, 0x00, 0x1C,
                'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
                'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), '5'.code.toByte()
            )
            val mp4MoovChunk = byteArrayOf(0x00, 0x00, 0x00, 0x08, 'm'.code.toByte(), 'o'.code.toByte(), 'o'.code.toByte(), 'v'.code.toByte())

            val loop = KNodeEventLoop()
            var receivedBytes = ByteArray(0)
            var rawWireText = ""
            var rawWireBytes = ByteArray(0)
            var streamingResClosed = false
            var streamingResDisposed = false
            var failure: Throwable? = null
            var openStreamRes: com.nexustools.knode.api.KNodeHttpServerResponse? = null

            val server = KNodeHttp.createServer { req, res ->
                if (req.url == "/chunked-mp4") {
                    res.writeHead(
                        statusCode = 200,
                        headers = mapOf(
                            "Content-Type" to "video/mp4",
                            "Transfer-Encoding" to "chunked",
                            "Content-Length" to "9999"
                        )
                    )
                    res.write(KNodeBuffer.wrap(mp4FtypPrefix))
                    res.end(KNodeBuffer.wrap(mp4MoovChunk))
                } else {
                    openStreamRes = res
                    res.onClose {
                        streamingResClosed = true
                        streamingResDisposed = res.isDisposed
                    }
                    res.writeHead(
                        statusCode = 200,
                        headers = mapOf(
                            "Content-Type" to "video/mp4",
                            "Transfer-Encoding" to "chunked"
                        )
                    )
                    res.write(KNodeBuffer.wrap(mp4FtypPrefix))
                }
            }

            var rawClient: com.nexustools.knode.api.KNodeNetSocket? = null
            var rawAbortClient: com.nexustools.knode.api.KNodeNetSocket? = null

            loop.withCurrent {
                server.listen(0, "127.0.0.1") {
                    val port = server.address()!!.port

                    // 1. KNodeHttp.get receives exact uncorrupted binary bytes
                    KNodeHttp.get("http://127.0.0.1:$port/chunked-mp4") { resp ->
                        val chunks = mutableListOf<ByteArray>()
                        resp.onData { buf -> chunks.add(buf.toByteArray()) }
                        resp.onEnd {
                            val total = chunks.sumOf { it.size }
                            val merged = ByteArray(total)
                            var offset = 0
                            for (c in chunks) {
                                c.copyInto(merged, destinationOffset = offset)
                                offset += c.size
                            }
                            receivedBytes = merged

                            // 2. Raw TCP socket verifies wire framing (<hex>\r\n...\r\n and 0\r\n\r\n)
                            val sock = KNode.net.connect(port, "127.0.0.1")
                            rawClient = sock
                            val wireChunks = mutableListOf<ByteArray>()
                            sock.onConnect {
                                sock.write(
                                    "GET /chunked-mp4 HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nConnection: close\r\n\r\n"
                                )
                            }
                            sock.onData { buf -> wireChunks.add(buf.toByteArray()) }
                            sock.onEnd {
                                val wireTotal = wireChunks.sumOf { it.size }
                                val wireMerged = ByteArray(wireTotal)
                                var wOff = 0
                                for (c in wireChunks) {
                                    c.copyInto(wireMerged, destinationOffset = wOff)
                                    wOff += c.size
                                }
                                rawWireBytes = wireMerged
                                rawWireText = wireMerged.decodeToString()

                                // 3. Premature client TCP disconnect closes active streaming response
                                val abortSock = KNode.net.connect(port, "127.0.0.1")
                                rawAbortClient = abortSock
                                abortSock.onConnect {
                                    abortSock.write(
                                        "GET /streaming-abort HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nConnection: close\r\n\r\n"
                                    )
                                }
                                abortSock.onData {
                                    abortSock.destroy()
                                    loop.setTimeout(60L) {
                                        server.close()
                                    }
                                }
                                abortSock.onError { /* expected on abort */ }
                            }
                            sock.onError { err -> failure = err; server.close() }
                        }
                    }.onError { err -> failure = err; server.close() }
                }
                server.onError { err -> failure = err; server.close() }
            }
            loop.run()

            rawClient?.destroy()
            rawAbortClient?.destroy()
            failure?.let { throw it }

            val expectedPayload = mp4FtypPrefix + mp4MoovChunk
            expect(receivedBytes.contentEquals(expectedPayload)).toBe(true)

            val headerMarker = "\r\n\r\n".encodeToByteArray()
            var bodyStart = -1
            for (i in 0..(rawWireBytes.size - headerMarker.size)) {
                if (rawWireBytes[i] == headerMarker[0] &&
                    rawWireBytes[i + 1] == headerMarker[1] &&
                    rawWireBytes[i + 2] == headerMarker[2] &&
                    rawWireBytes[i + 3] == headerMarker[3]
                ) {
                    bodyStart = i + headerMarker.size
                    break
                }
            }
            expect(bodyStart).toBeGreaterThan(0)
            val rawHeaders = rawWireBytes.copyOfRange(0, bodyStart).decodeToString()
            expect(rawHeaders).toContain("Transfer-Encoding: chunked")
            expect(rawHeaders).not.toContain("Content-Length:")

            val wireBodyPrefix = rawWireBytes.copyOfRange(bodyStart, minOf(bodyStart + 3, rawWireBytes.size)).decodeToString()
            expect(wireBodyPrefix).toBe("c\r\n")
            val wireBodyTail = rawWireBytes.copyOfRange(maxOf(bodyStart, rawWireBytes.size - 5), rawWireBytes.size).decodeToString()
            expect(wireBodyTail).toBe("0\r\n\r\n")

            expect(streamingResClosed).toBe(true)
            expect(streamingResDisposed).toBe(true)
            expect(openStreamRes).toBeNotNull()
        }

        it("prematureHttpClientRequestAbortDisposesActiveResponseAndRejectsLateWrites") {
            KNodeModuleRegistry.registerProvider(KNodeHttpModuleProvider)
            if (!KNodeHttp.isNativeBackend()) {
                return@it
            }

            val loop = KNodeEventLoop()
            var responseCloseFired = false
            var observedDisposed = false
            var writeAfterCloseRejected = false
            var failure: Throwable? = null

            lateinit var server: KNodeHttpServer
            server = KNodeHttp.createServer { _, res ->
                res.statusCode = 200
                res.setHeader("Content-Type", "application/octet-stream")
                res.onClose {
                    responseCloseFired = true
                    observedDisposed = res.isDisposed
                    try {
                        res.write(KNodeBuffer.from("after-close"))
                    } catch (_: Throwable) {
                        writeAfterCloseRejected = true
                    }
                    loop.setTimeout(20L) {
                        server.close()
                    }
                }
                res.write(KNodeBuffer.from("initial-chunk-"))
                res.flush()
            }

            val safetyTimer = loop.setTimeout(2_000L) {
                failure = AssertionError("Timed out waiting for premature client disconnect cleanup")
                server.close()
            }
            safetyTimer.unref()

            loop.withCurrent {
                server.listen(0, "127.0.0.1") {
                    val port = server.address()!!.port
                    lateinit var req: KNodeHttpClientRequest
                    req = KNodeHttp.request(
                        url = "http://127.0.0.1:$port/stream",
                        options = KNodeHttpRequestOptions(method = "GET")
                    ) { resp ->
                        resp.onData {
                            req.abort()
                        }
                    }
                    req.onError { /* expected on client abort */ }
                    req.end()
                }
                server.onError { err ->
                    failure = err
                    server.close()
                }
            }
            loop.run()
            safetyTimer.cancel()

            failure?.let { throw it }
            expect(responseCloseFired).toBe(true)
            expect(observedDisposed).toBe(true)
            expect(writeAfterCloseRejected).toBe(true)
        }

        it("chunkedFlushCompletesAcrossMultipleWritesWithoutDeadlock") {
            KNodeModuleRegistry.registerProvider(KNodeHttpModuleProvider)
            if (!KNodeHttp.isNativeBackend()) {
                return@it
            }

            val loop = KNodeEventLoop()
            var flushedCount = 0
            var receivedBytes = 0
            var status = 0
            var failure: Throwable? = null

            lateinit var server: KNodeHttpServer
            server = KNodeHttp.createServer { _, res ->
                res.statusCode = 200
                res.setHeader("Content-Type", "application/octet-stream")
                val chunk = KNodeBuffer.wrap(ByteArray(32 * 1024) { (it and 0x7F).toByte() })
                fun writeNext(remaining: Int) {
                    if (remaining <= 0) {
                        res.end()
                        return
                    }
                    res.write(chunk)
                    res.flush().then(
                        onFulfilled = {
                            flushedCount++
                            writeNext(remaining - 1)
                        },
                        onRejected = { err ->
                            failure = err
                            server.close()
                        }
                    )
                }
                writeNext(8)
            }

            loop.withCurrent {
                server.listen(0, "127.0.0.1") {
                    val port = server.address()!!.port
                    val req = KNodeHttp.request(
                        url = "http://127.0.0.1:$port/chunks",
                        options = KNodeHttpRequestOptions(method = "GET")
                    ) { resp ->
                        status = resp.statusCode ?: 0
                        resp.onData { buf -> receivedBytes += buf.length }
                        resp.onEnd { server.close() }
                        resp.onError { err ->
                            failure = err
                            server.close()
                        }
                    }
                    req.onError { err ->
                        failure = err
                        server.close()
                    }
                    req.end()
                }
                server.onError { err ->
                    failure = err
                    server.close()
                }
            }
            loop.run()

            failure?.let { throw it }
            expect(status).toBe(200)
            expect(flushedCount).toBe(8)
            expect(receivedBytes).toBe(8 * 32 * 1024)
        }

        it("httpServerEmitsClientErrorOnTruncatedChunkEofAndClientWritesHonorFlush") {
            if (!KNodeHttp.isNativeBackend()) return@it

            val loop = KNodeEventLoop()
            var clientErrSeen: Throwable? = null
            var echoBody = ""
            var failure: Throwable? = null

            val server = KNodeHttp.createServer { req, res ->
                val body = StringBuilder()
                req.onData { body.append(it.toString()) }
                req.onError { /* Request aborts cleanly on malformed EOF */ }
                req.onEnd {
                    res.writeHead(200)
                    res.end(KNodeBuffer.from("echo:${body.length}"))
                }
            }
            (server as HttpServer).on("clientError") { args ->
                if (clientErrSeen == null) clientErrSeen = args.firstOrNull() as? Throwable
                server.close()
            }

            loop.withCurrent {
                server.listen(0, "127.0.0.1") {
                    val port = server.address()!!.port
                    // 1) Normal request exceeding socket default highWaterMark exercises writeChunk backpressure flush
                    val bigPayload = KNodeBuffer.alloc(128 * 1024, 0x41)
                    val req = KNodeHttp.request("http://127.0.0.1:$port/big", KNodeHttpRequestOptions(method = "POST")) { resp ->
                        resp.onData { echoBody += it.toString() }
                        resp.onEnd {
                            // 2) Send truncated chunked HTTP/1.1 body over raw TCP and close -> server emits clientError
                            lateinit var rawSock: com.nexustools.knode.api.KNodeNetSocket
                            rawSock = com.nexustools.knode.modules.net.KNodeNet.connect(port, "127.0.0.1") {
                                rawSock.end(
                                    KNodeBuffer.from(
                                        "POST /bad HTTP/1.1\r\nHost: 127.0.0.1\r\nTransfer-Encoding: chunked\r\n\r\nA\r\nhi"
                                    )
                                ).catchError { }
                            }
                            rawSock.onError { }
                        }
                    }
                    req.onError { err -> failure = err; server.close() }
                    req.end(bigPayload)
                }
            }
            loop.run()

            failure?.let { throw it }
            expect(echoBody).toBe("echo:${128 * 1024}")
            expect(clientErrSeen).toBeNotNull()
        }
    }
}
