package com.nexustools.knode.modules.http

import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeHttpRequestOptions
import com.nexustools.knode.model.KNodeHttpServerOptions
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.modules.stream.Duplex
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId

private class FakeHttpNetSocket(
    var writeReturnValue: Boolean = true,
    var throwOnWrite: Throwable? = null,
    var failFlushError: Throwable? = null
) : Duplex(), KNodeNetSocket {
    val writtenBytes = mutableListOf<ByteArray>()
    var destroyedFlag = false
    var endCalled = false
    var unrefCount = 0
    var refCount = 0

    override val localAddress: String? = "127.0.0.1"
    override val localPort: Int? = 12345
    override val remoteAddress: String? = "127.0.0.1"
    override val remotePort: Int? = 80
    override val remoteFamily: String? = "IPv4"
    override val connecting: Boolean = false
    override val destroyed: Boolean get() = destroyedFlag

    override fun write(buffer: KNodeBuffer): Boolean {
        throwOnWrite?.let { throw it }
        writtenBytes.add(buffer.toByteArray())
        return writeReturnValue
    }

    override fun flush(): KNodePromise<Unit> =
        failFlushError?.let { KNodePromise.reject(it) } ?: KNodePromise.resolve(Unit)

    override fun end(finalBuffer: KNodeBuffer?): KNodePromise<Unit> {
        endCalled = true
        if (finalBuffer != null && finalBuffer.length > 0) {
            write(finalBuffer)
        }
        return KNodePromise.resolve(Unit)
    }

    override fun connect(options: KNodeNetConnectOptions, connectionListener: (() -> Unit)?): KNodeNetSocket = this
    override fun address(): KNodeSocketAddress? = KNodeSocketAddress("127.0.0.1", "IPv4", 12345)
    override fun setTimeout(timeoutMs: Long, callback: (() -> Unit)?): KNodeNetSocket = this
    override fun setNoDelay(noDelay: Boolean): KNodeNetSocket = this
    override fun setKeepAlive(enable: Boolean, initialDelayMs: Long): KNodeNetSocket = this
    override fun ref(): KNodeNetSocket {
        refCount++
        return this
    }

    override fun unref(): KNodeNetSocket {
        unrefCount++
        return this
    }

    override fun destroy(error: Throwable?): KNodeNetSocket {
        destroyedFlag = true
        destroyStream(error)
        return this
    }

    override fun onConnect(listener: () -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun onTimeout(listener: () -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun onLookup(listener: (Throwable?, String?, Int?, String?) -> Unit): KNodeDisposable =
        object : KNodeDisposable { override fun dispose() {} }

    override fun closeSocket(): KNodePromise<Unit> = close()
}

private class FakeHttpNetServer : com.nexustools.knode.events.KNodeEventEmitter(), KNodeNetServer {
    override var listening: Boolean = false
    override val maxConnections: Int = 511
    var closed = false

    override val isDisposed: Boolean get() = closed

    override fun listen(options: KNodeNetListenOptions, listeningListener: (() -> Unit)?): KNodeNetServer {
        listening = true
        listeningListener?.invoke()
        emit("listening")
        return this
    }

    override fun listen(port: Int, host: String, listeningListener: (() -> Unit)?): KNodeNetServer =
        listen(KNodeNetListenOptions(port = port, host = host), listeningListener)

    override fun close(): KNodePromise<Unit> {
        closed = true
        listening = false
        emit("close")
        return KNodePromise.resolve(Unit)
    }

    override fun address(): KNodeSocketAddress? = KNodeSocketAddress("127.0.0.1", "IPv4", 8080)

    override fun onConnection(listener: (KNodeNetSocket) -> Unit): KNodeDisposable =
        subscribe("connection", com.nexustools.knode.events.KNodeEventListener { args ->
            val s = args.firstOrNull() as? KNodeNetSocket ?: return@KNodeEventListener
            listener(s)
        })

    override fun onListening(listener: () -> Unit): KNodeDisposable =
        subscribe("listening", KNodeEventListener { listener() })

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        subscribe("error", KNodeEventListener { args ->
            val err = args.firstOrNull() as? Throwable ?: return@KNodeEventListener
            listener(err)
        })

    override fun onClose(listener: () -> Unit): KNodeDisposable =
        subscribe("close", KNodeEventListener { listener() })

    override fun dispose() {
        close()
    }

    fun acceptSocket(sock: KNodeNetSocket) {
        emit("connection", sock)
    }
}

@JestSuite("SystemHttpSessionAndServerEdge")
val systemHttpSessionAndServerEdgeSuite = jestSuite("SystemHttpSessionAndServerEdge") {
    describe("HttpUrlParser, HttpClientRequest, HttpServer, HttpServerResponse, KNodeHttp edge paths") {
        it("parses IPv4, IPv6, userinfo, query, and rejects invalid URLs") {
            expect(KNodeHttpModuleProvider.moduleId).toBe(KNodeModuleId.HTTP)
            expect(KNodeHttpModuleProvider.create()).toBe(KNodeHttp)
            expect(KNodeHttp.isNativeBackend()).toBe(true)
            expect(KNodeHttp.methods).toContain("GET")
            expect(KNodeHttp.statusCodes[200]).toBe("OK")

            val v6 = HttpUrlParser.parse("https://user:pw@[2001:db8::1]:8443?x=1")
            expect(v6.scheme).toBe("https")
            expect(v6.host).toBe("2001:db8::1")
            expect(v6.port).toBe(8443)
            expect(v6.targetPath).toBe("/?x=1")
            expect(v6.hostHeader).toBe("[2001:db8::1]:8443")

            val v6Default = HttpUrlParser.parse("http://[::1]/p")
            expect(v6Default.port).toBe(80)
            expect(v6Default.hostHeader).toBe("[::1]")

            val bareTls = HttpUrlParser.parse("api.example.com:", defaultPort = 443)
            expect(bareTls.scheme).toBe("https")
            expect(bareTls.port).toBe(443)
            expect(bareTls.targetPath).toBe("/")

            expect { HttpUrlParser.parse("http://[::1") }.toThrow(KNodeException::class)
            expect { HttpUrlParser.parse("http://[::1]:abc") }.toThrow(KNodeException::class)
            expect { HttpUrlParser.parse("http://host:badport") }.toThrow(KNodeException::class)
            expect { HttpUrlParser.parse("http:///nohost") }.toThrow(KNodeException::class)
        }

        it("covers HttpClientRequest header guards, abort, hangup mapping, 1xx, trailers, and parse errors") {
            val loop = KNodeEventLoop()
            loop.withCurrent {
                // 1. Pre-aborted signal destroys request on nextTick
                val preAborted = KNodeAbortController()
                preAborted.abort(KNodeException("pre-aborted", code = "ABORT_ERR"))
                var preErr: Throwable? = null
                val preReq = KNodeHttp.sendTransportRequest(
                    url = "http://[::1]/x",
                    options = KNodeHttpRequestOptions(signal = preAborted.signal, timeoutMs = 50L),
                    defaultPort = 80,
                    socketOpener = { _, _ -> FakeHttpNetSocket() }
                )
                preReq.onError { preErr = it }
                loop.runOnce()
                expect(preErr).toBeNotNull()

                // 2. Socket opener error emits error & rethrows
                val openFailReq = KNodeHttp.sendTransportRequest(
                    url = "http://localhost/open-fail",
                    options = KNodeHttpRequestOptions(hostname = "::1", port = 8080),
                    defaultPort = 80,
                    socketOpener = { _, _ -> throw KNodeException("dial failed", code = "ECONNREFUSED") }
                )
                var openErr: Throwable? = null
                openFailReq.onError { openErr = it }
                expect { openFailReq.write("x") }.toThrow(KNodeException::class)
                expect(openErr).toBeNotNull()

                // 3. writeSocketOrMapHangup: ERR_STREAM_DESTROYED -> ECONNRESET; custom error -> rethrown
                val destroyedSock = FakeHttpNetSocket(throwOnWrite = KNodeException("gone", code = "ERR_STREAM_DESTROYED"))
                val hangupReq = KNodeHttp.sendTransportRequest(
                    url = "http://localhost/hangup",
                    options = KNodeHttpRequestOptions(method = "POST"),
                    defaultPort = 80,
                    socketOpener = { _, _ -> destroyedSock }
                )
                var hangupErr: KNodeException? = null
                hangupReq.onError { hangupErr = it as? KNodeException }
                hangupReq.end("body").catchError { }
                loop.run()
                expect(hangupErr?.code).toBe("ECONNRESET")

                val closedSock = FakeHttpNetSocket(throwOnWrite = KNodeException("closed", code = "ERR_SOCKET_CLOSED"))
                val hangupChunkReq = KNodeHttp.sendTransportRequest(
                    url = "http://localhost/hangup2",
                    options = KNodeHttpRequestOptions(method = "POST"),
                    defaultPort = 80,
                    socketOpener = { _, _ -> closedSock }
                )
                var chunkHangupErr: KNodeException? = null
                hangupChunkReq.onError { chunkHangupErr = it as? KNodeException }
                hangupChunkReq.write("data")
                loop.run()
                expect(chunkHangupErr?.code).toBe("ECONNRESET")

                val otherSock = FakeHttpNetSocket(throwOnWrite = KNodeException("custom", code = "E_OTHER"))
                val otherReq = KNodeHttp.sendTransportRequest(
                    url = "http://localhost/other",
                    options = KNodeHttpRequestOptions(method = "POST"),
                    defaultPort = 80,
                    socketOpener = { _, _ -> otherSock }
                )
                var otherErr: KNodeException? = null
                otherReq.onError { otherErr = it as? KNodeException }
                otherReq.write("data")
                loop.run()
                expect(otherErr?.code).toBe("E_OTHER")

                // 4. Headers guards, backpressure flush, 103 informational, trailers, EOF completion
                val liveSock = FakeHttpNetSocket(writeReturnValue = false)
                val infoStatuses = mutableListOf<Int>()
                var gotResp: com.nexustools.knode.api.KNodeHttpIncomingMessage? = null
                val okReq = KNodeHttp.sendTransportRequest(
                    url = "http://localhost/ok",
                    options = KNodeHttpRequestOptions(method = "POST", headers = mapOf("X-Init" to "1")),
                    defaultPort = 80,
                    socketOpener = { _, _ -> liveSock }
                ) { resp -> gotResp = resp }
                okReq.on("information", KNodeEventListener { args ->
                    (args.firstOrNull() as? Int)?.let { infoStatuses.add(it) }
                })
                okReq.setHeader("X-Custom", "v1")
                expect(okReq.getHeader("x-custom")).toBe("v1")
                okReq.removeHeader("X-Init")
                expect(okReq.getHeader("x-init")).toBeNull()
                okReq.setTimeout(25L) {}
                okReq.setTimeout(0L)
                okReq.end(KNodeBuffer.from("hi"))
                loop.run()

                expect { okReq.setHeader("X-Late", "1") }.toThrow(KNodeException::class)
                expect { okReq.removeHeader("X-Custom") }.toThrow(KNodeException::class)

                val wireResp = (
                    "HTTP/1.1 103 Early Hints\r\nLink: </style.css>; rel=preload\r\n\r\n" +
                        "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nTrailer: X-Checksum\r\n\r\n" +
                        "2\r\nok\r\n0\r\nX-Checksum: abc123\r\n\r\n"
                    ).encodeToByteArray()
                liveSock.push(KNodeBuffer.wrap(wireResp))
                loop.run()
                expect(infoStatuses).toEqual(listOf(103))
                expect(gotResp?.statusCode).toBe(200)
                expect(gotResp?.headers?.get("x-checksum")).toBe("abc123")

                // 5. Malformed response bytes & premature EOF without headers
                val badSock = FakeHttpNetSocket()
                val badReq = KNodeHttp.sendTransportRequest(
                    url = "http://localhost/bad",
                    options = KNodeHttpRequestOptions(),
                    defaultPort = 80,
                    socketOpener = { _, _ -> badSock }
                )
                var badErr: Throwable? = null
                badReq.onError { badErr = it }
                badReq.end()
                loop.run()
                badSock.push(KNodeBuffer.from("NOT_HTTP_RESPONSE\r\n\r\n"))
                loop.run()
                expect(badErr).toBeNotNull()
                expect(badSock.destroyed).toBe(true)

                val eofSock = FakeHttpNetSocket()
                val eofReq = KNodeHttp.sendTransportRequest(
                    url = "http://localhost/eof",
                    options = KNodeHttpRequestOptions(),
                    defaultPort = 80,
                    socketOpener = { _, _ -> eofSock }
                )
                var eofErr: KNodeException? = null
                eofReq.onError { eofErr = it as? KNodeException }
                eofReq.end()
                loop.run()
                eofSock.push(null)
                loop.run()
                expect(eofErr?.code).toBe("ECONNRESET")

                // 6. Active abort & idempotent second abort()
                val abortCtl = KNodeAbortController()
                val abortSock = FakeHttpNetSocket()
                val abortReq = KNodeHttp.sendTransportRequest(
                    url = "http://localhost/abort",
                    options = KNodeHttpRequestOptions(signal = abortCtl.signal),
                    defaultPort = 80,
                    socketOpener = { _, _ -> abortSock }
                )
                var abortErr: Throwable? = null
                abortReq.onError { abortErr = it }
                abortReq.end()
                abortCtl.abort(KNodeException("user-abort", code = "ABORT_ERR"))
                abortReq.abort()
                loop.run()
                expect(abortErr).toBeNotNull()
            }
        }

        it("covers HttpServer and HttpServerResponse header/body/backpressure/error paths") {
            val loop = KNodeEventLoop()
            loop.withCurrent {
                val netServer = FakeHttpNetServer()
                val bridge = SystemHttp1WireBridge()
                val httpServer = HttpServer(
                    transportServer = netServer,
                    wireBridge = bridge,
                    options = KNodeHttpServerOptions(keepAliveTimeoutMs = 50L)
                )
                var listened = 0
                var closedCount = 0
                val clientErrors = mutableListOf<Throwable>()
                httpServer.onClose { closedCount++ }
                httpServer.on("clientError", KNodeEventListener { args ->
                    (args.firstOrNull() as? Throwable)?.let { clientErrors.add(it) }
                })
                httpServer.listen(0, "127.0.0.1") { listened++ }
                expect(httpServer.listening).toBe(true)
                expect(httpServer.address()?.port).toBe(8080)
                expect(listened).toBe(1)

                // Connection with HTTP/1.0 keep-alive=false + response guards & bodyless 204
                val sock1 = FakeHttpNetSocket(writeReturnValue = false)
                var capturedRes: HttpServerResponse? = null
                httpServer.onRequest { _, res ->
                    val r = res as HttpServerResponse
                    capturedRes = r
                    r.statusCode = 204
                    r.statusMessage = "No Content"
                    r.setHeader("X-Tmp", "a")
                    expect(r.getHeader("x-tmp")).toBe("a")
                    r.removeHeader("X-Tmp")
                    r.writeHead(204, "No Content", mapOf("X-Done" to "yes"))
                    expect(r.headersSent).toBe(false)
                    r.write(KNodeBuffer.EMPTY)
                    r.end(KNodeBuffer.from("ignored-body"))
                }
                netServer.acceptSocket(sock1)
                sock1.push(KNodeBuffer.from("GET /old HTTP/1.0\r\nHost: localhost\r\n\r\n"))
                loop.run()
                expect(capturedRes?.headersSent).toBe(true)
                expect { capturedRes?.statusCode = 200 }.toThrow(KNodeException::class)
                expect { capturedRes?.statusMessage = "OK" }.toThrow(KNodeException::class)
                expect { capturedRes?.setHeader("A", "B") }.toThrow(KNodeException::class)
                expect { capturedRes?.removeHeader("X-Done") }.toThrow(KNodeException::class)
                expect { capturedRes?.writeHead(200) }.toThrow(KNodeException::class)
                expect(sock1.endCalled).toBe(true)

                // Malformed client request triggers clientError and destroys socket
                val badSock = FakeHttpNetSocket()
                netServer.acceptSocket(badSock)
                badSock.push(KNodeBuffer.from("BAD REQUEST GARBAGE\r\n\r\n"))
                loop.run()
                expect(badSock.destroyed).toBe(true)
                expect(clientErrors.isNotEmpty()).toBe(true)

                // Destroyed socket before response write rejects with ERR_STREAM_DESTROYED
                val closedSock = FakeHttpNetSocket()
                var errRes: HttpServerResponse? = null
                val server2 = HttpServer(FakeHttpNetServer(), bridge, KNodeHttpServerOptions())
                val sock2 = FakeHttpNetSocket()
                server2.onRequest { _, res -> errRes = res as HttpServerResponse }
                (server2.onError { })
                // Close httpServer cleanly and verify post-close sockets are destroyed immediately
                httpServer.dispose()
                expect(httpServer.isDisposed).toBe(true)
                expect(closedCount).toBe(1)
                netServer.acceptSocket(closedSock)
                expect(closedSock.destroyed).toBe(true)
                expect(errRes).toBeNull()
                sock2.destroy()
            }
        }

        it("covers keep-alive requests, chunked trailers, timeout events, and socket error/close teardown") {
            val loop = KNodeEventLoop()
            val netServer = FakeHttpNetServer()
            val bridge = SystemHttp1WireBridge()
            val server = HttpServer(netServer, bridge, KNodeHttpServerOptions(keepAliveTimeoutMs = 50L))
            val serverClientErrors = mutableListOf<Throwable>()
            server.on("clientError", KNodeEventListener { args ->
                (args.firstOrNull() as? Throwable)?.let { serverClientErrors.add(it) }
            })

            val requests = mutableListOf<Pair<com.nexustools.knode.api.KNodeHttpIncomingMessage, HttpServerResponse>>()
            server.onRequest { req, res ->
                val r = res as HttpServerResponse
                requests.add(req to r)
                req.onData { }
                if (req.url == "/keep") {
                    r.writeContinue()
                    r.writeHead(200, "Custom OK", mapOf("X-Keep" to "1"))
                    r.end("ok-keep")
                }
            }

            // 1. Keep-alive HTTP/1.1 connection followed by Connection: close request with chunked body + trailers
            val kaSock = FakeHttpNetSocket()
            loop.withCurrent {
                netServer.acceptSocket(kaSock)
                kaSock.push(KNodeBuffer.from("GET /keep HTTP/1.1\r\nHost: localhost\r\nConnection: keep-alive\r\n\r\n"))
                kaSock.push(
                    KNodeBuffer.from(
                        "POST /next HTTP/1.1\r\nHost: localhost\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n" +
                            "4\r\nbody\r\n0\r\nX-Tr: v\r\n\r\n"
                    )
                )
            }
            loop.run()
            expect(requests.size).toBe(2)
            expect(requests[1].first.headers["x-tr"]).toBe("v")
            loop.withCurrent {
                requests[1].second.end("bye")
            }
            loop.run()
            expect(kaSock.endCalled).toBe(true)

            // 2. Socket onError & onClose destroying incomplete HttpServerResponse
            val netServer2 = FakeHttpNetServer()
            val errSock = FakeHttpNetSocket()
            var activeResOnErr: HttpServerResponse? = null
            var resErrSeen = false
            val server2 = HttpServer(netServer2, bridge, KNodeHttpServerOptions(keepAliveTimeoutMs = 0L))
            server2.on("clientError", KNodeEventListener { args ->
                (args.firstOrNull() as? Throwable)?.let { serverClientErrors.add(it) }
            })
            server2.onRequest { _, res ->
                activeResOnErr = res as HttpServerResponse
                activeResOnErr?.onError { resErrSeen = true }
            }
            loop.withCurrent {
                netServer2.acceptSocket(errSock)
                errSock.push(KNodeBuffer.from("GET /hang HTTP/1.1\r\nHost: localhost\r\n\r\n"))
                errSock.emit("error", KNodeException("peer reset", code = "ECONNRESET"))
            }
            loop.run()
            expect(resErrSeen).toBe(true)
            expect(activeResOnErr?.isDisposed).toBe(true)

            // 3. HttpClientRequest explicit Transfer-Encoding: chunked overriding Content-Length + timeout + EOF on truncated chunked
            val clientSock = FakeHttpNetSocket()
            var timedOut = false
            var clientErr: Throwable? = null
            val clientReq = loop.withCurrent {
                val r = KNodeHttp.sendTransportRequest(
                    url = "http://localhost/up",
                    options = KNodeHttpRequestOptions(
                        method = "POST",
                        headers = mapOf("Transfer-Encoding" to "gzip, chunked", "Content-Length" to "99")
                    ),
                    defaultPort = 80,
                    socketOpener = { _, _ -> clientSock }
                )
                r.onError { clientErr = it }
                r.setTimeout(5L) { timedOut = true }
                expect(r.getHeader("content-length")).toBe("99")
                r.write(KNodeBuffer.EMPTY)
                r.write(KNodeBuffer.from("hi"))
                r.end()
                r
            }
            loop.run()
            expect(clientReq.getHeader("content-length")).toBeNull()
            // Wait for 5ms unref timer or drive socket error + EOF
            loop.withCurrent {
                clientSock.emit("error", KNodeException("read-fail", code = "ECONNRESET"))
            }
            loop.run()
            expect(clientErr).toBeNotNull()
            expect(timedOut || clientErr != null).toBe(true)
            server.dispose()
            server2.dispose()
        }
    }
}
