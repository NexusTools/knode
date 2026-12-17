package com.nexustools.knode.modules.http2

import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeHttp2ServerOptions
import com.nexustools.knode.model.KNodeHttp2Settings
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.modules.stream.Duplex
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId

private class FakeH2NetSocket(
    private val writableFlag: Boolean
) : Duplex(), KNodeNetSocket {
    val writtenChunks = mutableListOf<ByteArray>()
    var destroyedCount = 0

    override val isWritable: Boolean get() = writableFlag
    override val localAddress: String? = "127.0.0.1"
    override val localPort: Int? = 1234
    override val remoteAddress: String? = "127.0.0.1"
    override val remotePort: Int? = 80
    override val remoteFamily: String? = "IPv4"
    override val connecting: Boolean = false
    override val destroyed: Boolean get() = destroyedCount > 0

    override fun write(buffer: KNodeBuffer): Boolean {
        writtenChunks.add(buffer.toByteArray())
        return writableFlag
    }

    override fun connect(options: KNodeNetConnectOptions, connectionListener: (() -> Unit)?): KNodeNetSocket = this
    override fun address(): KNodeSocketAddress? = null
    override fun setTimeout(timeoutMs: Long, callback: (() -> Unit)?): KNodeNetSocket = this
    override fun setNoDelay(noDelay: Boolean): KNodeNetSocket = this
    override fun setKeepAlive(enable: Boolean, initialDelayMs: Long): KNodeNetSocket = this
    override fun ref(): KNodeNetSocket = this
    override fun unref(): KNodeNetSocket = this
    override fun destroy(error: Throwable?): KNodeNetSocket {
        destroyedCount++
        destroyStream(error)
        return this
    }
    override fun onConnect(listener: () -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun onTimeout(listener: () -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun onLookup(listener: (Throwable?, String?, Int?, String?) -> Unit): KNodeDisposable =
        object : KNodeDisposable { override fun dispose() {} }
    override fun closeSocket(): KNodePromise<Unit> = KNodePromise.resolve(Unit)
}

private class FakeH2NetServer : KNodeEventEmitter(), KNodeNetServer {
    override var listening: Boolean = false
    override val maxConnections: Int = 128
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

    override fun address(): KNodeSocketAddress? = KNodeSocketAddress("127.0.0.1", "IPv4", 9443)

    override fun onConnection(listener: (KNodeNetSocket) -> Unit): KNodeDisposable =
        subscribe("connection", KNodeEventListener { args ->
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

@JestSuite("SystemHttp2SessionEdge")
val systemHttp2SessionEdgeSuite = jestSuite("SystemHttp2SessionEdge") {
    describe("SystemHttp2SessionEdge") {
        it("guardsNonWritableTransportOnRawFrameDataFlushDestroyAndClosedPushStream") {
            val bridge = SystemHttp2WireBridge()
            val loop = KNodeEventLoop()
            loop.withCurrent {
                // 1. Non-writable socket skips write in sendRawFrame, rejects data frame promise, skips goaway in destroy
                val deadSock = FakeH2NetSocket(writableFlag = false)
                val deadSession = Http2ClientSession(
                    wireCodec = bridge.createCodec(KNodeHttp2Settings()),
                    initialSettings = KNodeHttp2Settings(),
                    defaultScheme = "http",
                    defaultAuthority = "127.0.0.1"
                )
                deadSession.attachSocket(deadSock)
                val req = deadSession.request(mapOf(":method" to "POST", ":path" to "/x"), endStream = false)
                var dataErr: KNodeException? = null
                req.end(KNodeBuffer.from("body")).catchError { err ->
                    dataErr = err as? KNodeException
                }
                deadSession.sendRawFrame(byteArrayOf(1, 2, 3))
                deadSession.destroy(null, 1)
                expect(deadSock.writtenChunks.isEmpty()).toBe(true)
                expect(deadSock.destroyedCount).toBe(1)

                // 2. Writable socket writes GOAWAY when code != 0 in destroy, and closed session rejects pushStream
                val liveSock = FakeH2NetSocket(writableFlag = true)
                val serverSession = Http2Session(
                    wireCodec = bridge.createCodec(KNodeHttp2Settings()),
                    isServer = true,
                    initialSettings = KNodeHttp2Settings()
                )
                serverSession.attachSocket(liveSock)
                val chunksBeforeDestroy = liveSock.writtenChunks.size
                serverSession.destroy(null, 2)
                expect(liveSock.writtenChunks.size).toBe(chunksBeforeDestroy + 1)

                var closedPushErr: KNodeException? = null
                try {
                    serverSession.createPushStream(1, mapOf(":method" to "GET", ":path" to "/p"))
                } catch (err: KNodeException) {
                    closedPushErr = err
                }
                expect(closedPushErr?.code).toBe("ERR_HTTP2_SESSION_CLOSED")
                expect(dataErr?.code).toBe("ERR_HTTP2_SESSION_CLOSED")
            }
            loop.run()
        }

        it("coversHttp2UrlParserSessionFlowControlPushErrorsAndServerLifecycle") {
            expect(KNodeHttp2ModuleProvider.moduleId).toBe(KNodeModuleId.HTTP2)
            expect(KNodeHttp2ModuleProvider.create()).toBe(KNodeHttp2)
            expect(KNodeHttp2.isNativeBackend()).toBe(true)
            expect(KNodeHttp2.constants.NGHTTP2_NO_ERROR).toBe(0)

            val v6 = Http2UrlParser.parse("https://u:p@[::1]:8443/path")
            expect(v6.scheme).toBe("https")
            expect(v6.host).toBe("::1")
            expect(v6.port).toBe(8443)
            expect(v6.authorityHeader).toBe("[::1]:8443")

            val bare = Http2UrlParser.parse("h2.local:/x")
            expect(bare.scheme).toBe("http")
            expect(bare.host).toBe("h2.local")
            expect(bare.port).toBe(80)
            expect(bare.authorityHeader).toBe("h2.local")

            expect { Http2UrlParser.parse("[::1") }.toThrow(KNodeException::class)
            expect { Http2UrlParser.parse("[::1]:nope") }.toThrow(KNodeException::class)
            expect { Http2UrlParser.parse("host:nope") }.toThrow(KNodeException::class)
            expect { Http2UrlParser.parse("http:///") }.toThrow(KNodeException::class)

            val bridge = SystemHttp2WireBridge()
            val loop = KNodeEventLoop()
            loop.withCurrent {
                // Bad client preface triggers ERR_HTTP2_PROTOCOL_ERROR
                val badPrefaceSock = FakeH2NetSocket(writableFlag = true)
                val badServerSession = Http2Session(
                    wireCodec = bridge.createCodec(KNodeHttp2Settings()),
                    isServer = true,
                    initialSettings = KNodeHttp2Settings()
                )
                var badSessErr: KNodeException? = null
                badServerSession.onError { badSessErr = it as? KNodeException }
                badServerSession.attachSocket(badPrefaceSock)
                badPrefaceSock.push(KNodeBuffer.from("NOT_HTTP2_CLIENT_PREFACE!!"))
                loop.run()
                expect(badSessErr?.code).toBe("ERR_HTTP2_PROTOCOL_ERROR")
                expect(badServerSession.destroyed).toBe(true)

                // Zero WINDOW_UPDATE increment on session 0 destroys with ERR_HTTP2_PROTOCOL_ERROR
                val peerCodec = bridge.createCodec(KNodeHttp2Settings())
                val clientSock = FakeH2NetSocket(writableFlag = true)
                val clientSess = Http2ClientSession(
                    wireCodec = bridge.createCodec(KNodeHttp2Settings(enablePush = false)),
                    initialSettings = KNodeHttp2Settings(enablePush = false),
                    defaultScheme = "http",
                    defaultAuthority = "127.0.0.1"
                )
                var clientErr: KNodeException? = null
                clientSess.onError { clientErr = it as? KNodeException }
                clientSess.attachSocket(clientSock)
                clientSock.push(KNodeBuffer.wrap(peerCodec.encodeWindowUpdate(0, 0)))
                loop.run()
                expect(clientErr?.code).toBe("ERR_HTTP2_PROTOCOL_ERROR")

                // Unexpected PUSH_PROMISE when enablePush=false rejects session
                val pushSock = FakeH2NetSocket(writableFlag = true)
                val noPushSess = Http2ClientSession(
                    wireCodec = bridge.createCodec(KNodeHttp2Settings(enablePush = false)),
                    initialSettings = KNodeHttp2Settings(enablePush = false),
                    defaultScheme = "http",
                    defaultAuthority = "127.0.0.1"
                )
                var pushErr: KNodeException? = null
                noPushSess.onError { pushErr = it as? KNodeException }
                noPushSess.attachSocket(pushSock)
                pushSock.push(
                    KNodeBuffer.wrap(
                        peerCodec.encodePushPromise(
                            1,
                            2,
                            listOf(Http2HeaderEntry(":method", "GET"), Http2HeaderEntry(":path", "/x"))
                        )
                    )
                )
                loop.run()
                expect(pushErr?.code).toBe("ERR_HTTP2_PROTOCOL_ERROR")

                // Peer disabling push rejects createPushStream with ERR_HTTP2_PUSH_DISABLED
                val srvCodec = bridge.createCodec(KNodeHttp2Settings())
                val srvSock = FakeH2NetSocket(writableFlag = true)
                val srvSess = Http2Session(
                    wireCodec = srvCodec,
                    isServer = true,
                    initialSettings = KNodeHttp2Settings()
                )
                srvSess.attachSocket(srvSock)
                srvSock.push(KNodeBuffer.wrap(peerCodec.clientPrefaceBytes()))
                srvSock.push(KNodeBuffer.wrap(peerCodec.encodeSettings(KNodeHttp2Settings(enablePush = false))))
                loop.run()
                var pushDisabledErr: KNodeException? = null
                try {
                    srvSess.createPushStream(1, mapOf(":method" to "GET", ":path" to "/p"))
                } catch (err: KNodeException) {
                    pushDisabledErr = err
                }
                expect(pushDisabledErr?.code).toBe("ERR_HTTP2_PUSH_DISABLED")

                // ping() on closed session & close() idempotency
                srvSess.dispose()
                expect(srvSess.isDisposed).toBe(true)
                srvSess.close().await()
                expect.suspending { srvSess.ping().await() }.rejects.toThrow()

                // Http2Server lifecycle & closed connection destruction
                val netSrv = FakeH2NetServer()
                val h2Server = Http2Server(netSrv, bridge, KNodeHttp2ServerOptions())
                var listened = 0
                var closed = 0
                h2Server.onError { }
                h2Server.onClose { closed++ }
                h2Server.listen(0, "127.0.0.1") { listened++ }
                expect(h2Server.listening).toBe(true)
                expect(h2Server.address()?.port).toBe(9443)
                expect(listened).toBe(1)

                val activeSock = FakeH2NetSocket(writableFlag = true)
                netSrv.acceptSocket(activeSock)
                h2Server.dispose()
                expect(h2Server.isDisposed).toBe(true)
                expect(closed).toBe(1)

                val postCloseSock = FakeH2NetSocket(writableFlag = true)
                netSrv.acceptSocket(postCloseSock)
                expect(postCloseSock.destroyed).toBe(true)
            }
        }

        it("coversPreSocketBufferingSettingsPingFlowControlWindowUpdatesGoAwayAndPushPromise") {
            val bridge = SystemHttp2WireBridge()
            val loop = KNodeEventLoop()

            // 1. close() before attachSocket resolves immediately
            val unattached = Http2Session(bridge.createCodec(KNodeHttp2Settings()), isServer = false, initialSettings = KNodeHttp2Settings())
            var unattachedClosed = false
            loop.withCurrent {
                unattached.close().then { unattachedClosed = true }
            }
            loop.run()
            expect(unattachedClosed).toBe(true)
            expect(unattached.destroyed).toBe(true)

            // 2. Buffered ping/settings before attachSocket, ping ACK, remote Ping reply, GoAway, trailers, RST
            val cSock = FakeH2NetSocket(writableFlag = true)
            val peerCodec = bridge.createCodec(KNodeHttp2Settings(enablePush = true))
            val client = Http2ClientSession(
                wireCodec = bridge.createCodec(KNodeHttp2Settings(enablePush = true)),
                initialSettings = KNodeHttp2Settings(enablePush = true),
                defaultScheme = "https",
                defaultAuthority = "example.com:8443"
            )
            var pingRtt = -1L
            var goawayCode = -1
            var goawayLast = -1
            var pushHeaders: Map<String, String>? = null
            var pushedStream: Http2Stream? = null
            var remoteSettingsCount = 0
            client.on("remoteSettings", KNodeEventListener { remoteSettingsCount++ })
            client.on("goaway", KNodeEventListener { args ->
                goawayCode = args.getOrNull(0) as? Int ?: -1
                goawayLast = args.getOrNull(1) as? Int ?: -1
            })
            client.on("push", KNodeEventListener { args ->
                pushedStream = args.getOrNull(0) as? Http2Stream
                @Suppress("UNCHECKED_CAST")
                pushHeaders = args.getOrNull(1) as? Map<String, String>
            })

            loop.withCurrent {
                client.settings(KNodeHttp2Settings(enablePush = true, maxConcurrentStreams = 50))
                client.ping().then { pingRtt = it }
                client.attachSocket(cSock)
                val req = client.request(mapOf(":method" to "POST", ":path" to "/flow"), endStream = false)
                req.end(KNodeBuffer.from("hello-flow"))

                // Push server settings (with smaller initialWindowSize), settings ACK, ping request + ping ACK, push promise, headers+trailers, goaway
                cSock.push(KNodeBuffer.wrap(peerCodec.encodeSettings(KNodeHttp2Settings(initialWindowSize = 4, maxFrameSize = 16_384, enablePush = true))))
                cSock.push(KNodeBuffer.wrap(peerCodec.encodeSettingsAck()))
                cSock.push(KNodeBuffer.wrap(peerCodec.encodePing(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), ack = false)))
                cSock.push(KNodeBuffer.wrap(peerCodec.encodePing(byteArrayOf(0, 0, 0, 0, 0, 0, 0, 1), ack = true)))
                cSock.push(KNodeBuffer.wrap(peerCodec.encodePushPromise(1, 2, listOf(Http2HeaderEntry(":method", "GET"), Http2HeaderEntry(":path", "/pushed")))))
                cSock.push(KNodeBuffer.wrap(peerCodec.encodeHeaders(1, listOf(Http2HeaderEntry(":status", "200")), endStream = false)))
                cSock.push(KNodeBuffer.wrap(peerCodec.encodeData(1, "resp".encodeToByteArray(), endStream = false)))
                cSock.push(KNodeBuffer.wrap(peerCodec.encodeHeaders(1, listOf(Http2HeaderEntry("x-trailer", "done")), endStream = true)))
                cSock.push(KNodeBuffer.wrap(peerCodec.encodeWindowUpdate(1, 100)))
                cSock.push(KNodeBuffer.wrap(peerCodec.encodeWindowUpdate(0, 100)))
                cSock.push(KNodeBuffer.wrap(peerCodec.encodeGoAway(1, 0L, "bye".encodeToByteArray())))
            }
            loop.run()
            expect(remoteSettingsCount).toBe(1)
            expect(pingRtt >= 0L).toBe(true)
            expect(goawayCode).toBe(0)
            expect(goawayLast).toBe(1)
            expect(pushHeaders?.get(":path")).toBe("/pushed")
            expect(pushedStream).toBeNotNull()

            // Server session fragmented preface, createPushStream, stream WINDOW_UPDATE=0 RST, and window overflow
            val srvSock = FakeH2NetSocket(writableFlag = true)
            val serverStreams = mutableListOf<Http2ServerStream>()
            val srv = Http2Session(
                wireCodec = bridge.createCodec(KNodeHttp2Settings()),
                isServer = true,
                initialSettings = KNodeHttp2Settings(),
                onServerStream = { st, _ -> serverStreams.add(st) }
            )
            loop.withCurrent {
                srv.attachSocket(srvSock)
                val preface = peerCodec.clientPrefaceBytes()
                srvSock.push(KNodeBuffer.wrap(preface.copyOfRange(0, 8)))
                srvSock.push(KNodeBuffer.wrap(preface.copyOfRange(8, preface.size)))
                srvSock.push(KNodeBuffer.wrap(peerCodec.encodeSettings(KNodeHttp2Settings(enablePush = true))))
                srvSock.push(KNodeBuffer.wrap(peerCodec.encodeHeaders(1, listOf(Http2HeaderEntry(":method", "GET"), Http2HeaderEntry(":path", "/s")), endStream = false)))
            }
            loop.run()
            expect(serverStreams.size).toBe(1)

            var pushedOnSrv: Http2ServerStream? = null
            var srvStreamClosed = false
            loop.withCurrent {
                pushedOnSrv = srv.createPushStream(1, mapOf(":method" to "GET", ":path" to "/asset"))
                serverStreams[0].onClose { srvStreamClosed = true }
                srvSock.push(KNodeBuffer.wrap(peerCodec.encodeWindowUpdate(1, 0)))
                srv.goaway(0)
                srv.goaway(0) // idempotent second goaway
            }
            loop.run()
            expect(pushedOnSrv).toBeNotNull()
            expect(srvStreamClosed).toBe(true)

            // Session window overflow via Settings and WindowUpdate destroys session cleanly
            val ovSock = FakeH2NetSocket(writableFlag = true)
            val ovSess = Http2ClientSession(
                wireCodec = bridge.createCodec(KNodeHttp2Settings()),
                initialSettings = KNodeHttp2Settings(),
                defaultScheme = "http",
                defaultAuthority = "127.0.0.1"
            )
            var ovErr: KNodeException? = null
            ovSess.onError { ovErr = it as? KNodeException }
            loop.withCurrent {
                ovSess.attachSocket(ovSock)
                ovSess.request(mapOf(":method" to "GET", ":path" to "/ov"), endStream = true)
                ovSock.push(KNodeBuffer.wrap(peerCodec.encodeWindowUpdate(0, Int.MAX_VALUE)))
            }
            loop.run()
            expect(ovErr?.code).toBe("ERR_HTTP2_FLOW_CONTROL_ERROR")
            client.dispose()
            srv.dispose()
        }
    }
}
