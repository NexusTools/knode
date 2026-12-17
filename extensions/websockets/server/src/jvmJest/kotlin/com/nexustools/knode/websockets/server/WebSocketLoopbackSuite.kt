package com.nexustools.knode.websockets.server

import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeHttpRequestOptions
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.modules.http.KNodeHttp
import com.nexustools.knode.modules.net.KNodeNet
import com.nexustools.knode.websockets.client.WebSocketClient
import com.nexustools.knode.websockets.client.WebSocketClientOptions
import com.nexustools.knode.websockets.common.WsCloseCode
import com.nexustools.knode.websockets.common.WsDeflateConfig
import com.nexustools.knode.websockets.common.WsException
import com.nexustools.knode.websockets.common.WsFrame
import com.nexustools.knode.websockets.common.WsFrameEncoder
import com.nexustools.knode.websockets.common.WsOpcode
import com.nexustools.knode.websockets.common.WsReadyState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout

@JestSuite
val webSocketLoopbackSuite: JestSuiteNode = jestSuite("WebSocketLoopbackSuite") {
    describe("standalone WebSocketServer <-> WebSocketClient loopback") {
        val activeServers = ArrayList<WebSocketServer>()
        val activeClients = ArrayList<WebSocketClient>()

        afterEach {
            for (c in activeClients) {
                c.terminate()
            }
            activeClients.clear()
            for (s in activeServers) {
                s.closeAwait()
            }
            activeServers.clear()
        }

        it("completes RFC 6455 upgrade, subprotocol negotiation, text/binary exchange, ping/pong, and clean close") {
            val loop = KNodeEventLoop.current()
            val server = WebSocketServer(
                WebSocketServerOptions(
                    host = "127.0.0.1",
                    port = 0,
                    path = "/chat",
                    protocols = listOf("json", "v2"),
                    perMessageDeflate = WsDeflateConfig(enabled = true, thresholdBytes = 32),
                    loop = loop
                )
            )
            activeServers.add(server)

            val serverEvents = ArrayList<String>()
            val serverConnDef = CompletableDeferred<WebSocketConnection>()
            val serverClosedDef = CompletableDeferred<Unit>()
            val clientClosedDef = CompletableDeferred<Triple<Int, String, Boolean>>()

            server.onConnection { conn, req ->
                serverConnDef.complete(conn)
                serverEvents.add("proto=${conn.protocol};header=${req.headers["x-custom"]}")
                conn.onMessage { msg ->
                    if (!msg.isBinary) {
                        serverEvents.add("text:${msg.asText()}")
                        conn.send("echo:${msg.asText()}")
                    } else {
                        serverEvents.add("bin:${msg.asByteArray().size}")
                        conn.send(msg.asByteArray().reversedArray())
                    }
                }
                conn.onClose { _, _, _ ->
                    if (!serverClosedDef.isCompleted) serverClosedDef.complete(Unit)
                }
            }

            val port = server.listenAwait()
            expect(port).toBeGreaterThan(0)

            val client = WebSocketClient(
                WebSocketClientOptions(
                    url = "ws://127.0.0.1:$port/chat",
                    protocols = listOf("v2", "json"),
                    headers = mapOf("X-Custom" to "knode-ws"),
                    perMessageDeflate = WsDeflateConfig(enabled = true, thresholdBytes = 32),
                    fragmentThresholdBytes = 10,
                    loop = loop
                )
            )
            activeClients.add(client)

            val textDef = CompletableDeferred<String>()
            val binDef = CompletableDeferred<List<Byte>>()
            val pongDef = CompletableDeferred<String>()
            client.onMessage { msg ->
                if (!msg.isBinary && !textDef.isCompleted) textDef.complete(msg.asText())
                if (msg.isBinary && !binDef.isCompleted) binDef.complete(msg.asByteArray().toList())
            }
            client.onPong { buf ->
                if (!pongDef.isCompleted) pongDef.complete(buf.toString(KNodeBufferEncoding.UTF8))
            }
            client.onClose { code, reason, wasClean ->
                if (!clientClosedDef.isCompleted) clientClosedDef.complete(Triple(code, reason, wasClean))
            }

            client.connectAwait()
            expect(client.isOpen).toBe(true)
            expect(client.protocol).toBe("v2")

            val largeText = "Compressed-and-fragmented message payload for RFC 7692 + RFC 6455 verification!"
            client.sendAwait(largeText)
            client.sendAwait(byteArrayOf(10, 20, 30, 40))
            client.ping(KNodeBuffer.from("hb-ping"))

            expect(withTimeout(5_000L) { textDef.await() }).toBe("echo:$largeText")
            expect(withTimeout(5_000L) { binDef.await() }).toEqual(listOf(40.toByte(), 30.toByte(), 20.toByte(), 10.toByte()))
            expect(withTimeout(5_000L) { pongDef.await() }).toBe("hb-ping")

            val serverConn = withTimeout(5_000L) { serverConnDef.await() }
            expect(serverEvents[0]).toBe("proto=v2;header=knode-ws")
            expect(serverEvents).toContain("text:$largeText")
            expect(serverEvents).toContain("bin:4")

            client.closeAwait(WsCloseCode.NORMAL_CLOSURE.code, "bye")
            withTimeout(5_000L) { serverClosedDef.await() }
            val clientClosedInfo = withTimeout(5_000L) { clientClosedDef.await() }

            expect(serverConn.readyState).toBe(WsReadyState.CLOSED)
            expect(clientClosedInfo.first).toBe(WsCloseCode.NORMAL_CLOSURE.code)
            expect(clientClosedInfo.second).toBe("bye")
            expect(clientClosedInfo.third).toBe(true)
        }

        it("multiplexes HTTP requests and WebSocket upgrades cleanly via WsHttpServer and broadcasts to tracked clients") {
            val loop = KNodeEventLoop.current()
            val httpServer = WsHttpServer.create { req, res ->
                res.statusCode = 200
                res.setHeader("Content-Type", "text/plain")
                res.end(KNodeBuffer.from("http:${req.url}"))
            }
            val wss = WebSocketServer(
                WebSocketServerOptions(
                    httpServer = httpServer,
                    path = "/ws",
                    loop = loop
                )
            )
            activeServers.add(wss)

            expect(httpServer.address()).toBeNull()

            val boundPortDef = CompletableDeferred<Int>()
            httpServer.listen(0, "127.0.0.1") {
                boundPortDef.complete(httpServer.address()?.port ?: 0)
            }
            val boundPort = withTimeout(5_000L) { boundPortDef.await() }

            val twoConnected = CompletableDeferred<Unit>()
            wss.onConnection { _, _ ->
                if (wss.clients.size >= 2 && !twoConnected.isCompleted) {
                    twoConnected.complete(Unit)
                }
            }

            val c1 = WebSocketClient("ws://127.0.0.1:$boundPort/ws", options = WebSocketClientOptions(loop = loop))
            val c2 = WebSocketClient("ws://127.0.0.1:$boundPort/ws", options = WebSocketClientOptions(loop = loop))
            activeClients.add(c1)
            activeClients.add(c2)

            val rx1Def = CompletableDeferred<String>()
            val rx2Def = CompletableDeferred<String>()
            val binRx = mutableListOf<String>()
            val binDone = CompletableDeferred<Unit>()
            c1.onText { if (!rx1Def.isCompleted) rx1Def.complete(it) }
            c2.onText { if (!rx2Def.isCompleted) rx2Def.complete(it) }
            c1.onBinary { binRx.add("c1:${it.size}"); if (!binDone.isCompleted) binDone.complete(Unit) }
            c2.onBinary { binRx.add("c2:${it.size}"); if (!binDone.isCompleted) binDone.complete(Unit) }

            c1.connectAwait()
            c2.connectAwait()
            withTimeout(5_000L) { twoConnected.await() }

            wss.broadcast("room-announcement").await()
            expect(withTimeout(5_000L) { rx1Def.await() }).toBe("room-announcement")
            expect(withTimeout(5_000L) { rx2Def.await() }).toBe("room-announcement")

            // Predicate-filtered binary broadcast delivers to exactly 1 matching client
            val firstId = wss.clients.first().id
            wss.broadcast(byteArrayOf(0x42, 0x43)) { conn -> conn.id == firstId }.await()
            withTimeout(5_000L) { binDone.await() }
            expect(binRx).toHaveLength(1)
            expect(binRx[0]).toContain(":2")

            val httpRespDef = CompletableDeferred<String>()
            val httpReq = KNodeHttp.request(
                url = "http://127.0.0.1:$boundPort/health",
                options = KNodeHttpRequestOptions(method = "GET")
            ) { res ->
                res.readAll().then { buf ->
                    httpRespDef.complete(buf.toString(KNodeBufferEncoding.UTF8))
                }
            }
            httpReq.end()
            expect(withTimeout(5_000L) { httpRespDef.await() }).toBe("http:/health")

            httpServer.close().await()
        }

        it("supports noServer + handleUpgrade, custom verifyClient/selectProtocol, maxPayload enforcement, and invalid HTTP upgrade rejections") {
            val loop = KNodeEventLoop.current()
            val httpServer = WsHttpServer.create()
            val chatWss = WebSocketServer(
                WebSocketServerOptions(
                    noServer = true,
                    protocols = listOf("p1", "p2"),
                    selectProtocol = { offered -> offered.lastOrNull() },
                    verifyClient = { req -> req.headers["x-auth"] == "allow" },
                    maxPayloadBytes = 32L,
                    loop = loop
                )
            )
            activeServers.add(chatWss)

            httpServer.onUpgrade { req, sock, head ->
                if (req.pathname == "/manual") {
                    chatWss.handleUpgrade(req, sock, head)
                } else {
                    sock.write(KNodeBuffer.from("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n"))
                    sock.end()
                }
            }

            val boundDef = CompletableDeferred<Int>()
            httpServer.listen(0, "127.0.0.1") { boundDef.complete(httpServer.address()?.port ?: 0) }
            val port = withTimeout(5_000L) { boundDef.await() }

            try {
                // 1. verifyClient rejects unauthorized client (401)
                val denied = WebSocketClient(
                    WebSocketClientOptions(url = "ws://127.0.0.1:$port/manual", headers = mapOf("X-Auth" to "deny"), loop = loop)
                )
                activeClients.add(denied)
                expect.suspending { denied.connectAwait() }.rejects.toThrow("401")

                // 2. Invalid Sec-WebSocket-Version (426) & invalid key (400) via raw TCP
                suspend fun rawUpgradeStatus(rawRequest: String): String {
                    val sock = KNodeNet.connect(KNodeNetConnectOptions(port = port, host = "127.0.0.1"))
                    val respDef = CompletableDeferred<String>()
                    val connDef = CompletableDeferred<Unit>()
                    sock.onConnect { connDef.complete(Unit) }
                    sock.onData { buf ->
                        if (!respDef.isCompleted) respDef.complete(buf.toString(KNodeBufferEncoding.UTF8))
                    }
                    withTimeout(5_000L) { connDef.await() }
                    sock.write(KNodeBuffer.from(rawRequest))
                    val resp = withTimeout(5_000L) { respDef.await() }
                    sock.destroy()
                    return resp.lineSequence().first()
                }

                val badMethod = rawUpgradeStatus(
                    "POST /manual HTTP/1.1\r\nHost: 127.0.0.1\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nX-Auth: allow\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n\r\n"
                )
                expect(badMethod).toContain("405")

                val badVersion = rawUpgradeStatus(
                    "GET /manual HTTP/1.1\r\nHost: 127.0.0.1\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nX-Auth: allow\r\nSec-WebSocket-Version: 12\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n\r\n"
                )
                expect(badVersion).toContain("426")

                val badKey = rawUpgradeStatus(
                    "GET /manual HTTP/1.1\r\nHost: 127.0.0.1\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nX-Auth: allow\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: bad\r\n\r\n"
                )
                expect(badKey).toContain("400")

                // 3. Authorized client with selectProtocol + maxPayloadBytes rejection (1009)
                val serverErrDef = CompletableDeferred<Throwable>()
                val serverConnDef = CompletableDeferred<WebSocketConnection>()
                chatWss.onConnection { conn, _ ->
                    serverConnDef.complete(conn)
                    conn.onError { if (!serverErrDef.isCompleted) serverErrDef.complete(it) }
                }
                val good = WebSocketClient(
                    WebSocketClientOptions(
                        url = "ws://127.0.0.1:$port/manual",
                        protocols = listOf("p1", "p2"),
                        headers = mapOf("X-Auth" to "allow"),
                        loop = loop
                    )
                )
                activeClients.add(good)
                val clientCloseDef = CompletableDeferred<Int>()
                good.onClose { code, _, _ -> if (!clientCloseDef.isCompleted) clientCloseDef.complete(code) }
                good.connectAwait()
                expect(good.protocol).toBe("p2")

                // Trigger maxPayloadBytes (32) violation
                good.sendAwait("X".repeat(64))
                expect(withTimeout(5_000L) { serverErrDef.await() }.message).toContain("maxPayloadBytes")
                expect(withTimeout(5_000L) { clientCloseDef.await() }).toBe(WsCloseCode.MESSAGE_TOO_BIG.code)
                expect(withTimeout(5_000L) { serverConnDef.await() }.readyState).toBe(WsReadyState.CLOSED)
            } finally {
                httpServer.close().await()
            }
        }

        it("covers WebSocketServerOptions bounds, HTTP 426, and WebSocketConnection sendAwait/ping/pong/terminate") {
            val loop = KNodeEventLoop.current()

            expect { WebSocketServerOptions(port = -1) }.toThrow("port")
            expect { WebSocketServerOptions(maxPayloadBytes = 0L) }.toThrow("maxPayloadBytes")
            expect { WebSocketServerOptions(fragmentThresholdBytes = -1) }.toThrow("fragmentThresholdBytes")

            val srv = WebSocketServer(
                WebSocketServerOptions(
                    host = "127.0.0.1",
                    port = 0,
                    fragmentThresholdBytes = 6,
                    closeTimeoutMs = 40L,
                    autoPong = false,
                    loop = loop
                )
            )
            activeServers.add(srv)

            val srvTextDef = CompletableDeferred<String>()
            val srvBinDef = CompletableDeferred<Int>()
            val srvPingDef = CompletableDeferred<String>()
            val srvPongDef = CompletableDeferred<String>()
            val srvConnDef = CompletableDeferred<WebSocketConnection>()

            srv.onConnection { conn, _ ->
                if (!srvConnDef.isCompleted) srvConnDef.complete(conn)
                conn.onText { t -> if (!srvTextDef.isCompleted) srvTextDef.complete(t) }
                conn.onBinary { b -> if (!srvBinDef.isCompleted) srvBinDef.complete(b.size) }
                conn.onPing { p ->
                    if (!srvPingDef.isCompleted) srvPingDef.complete(p.toString(KNodeBufferEncoding.UTF8))
                    conn.pong(p)
                }
                conn.onPong { p -> if (!srvPongDef.isCompleted) srvPongDef.complete(p.toString(KNodeBufferEncoding.UTF8)) }
                conn.onError {}
            }

            val port = srv.listenAwait()
            val http426Def = CompletableDeferred<Int>()
            val req = KNodeHttp.request(
                "http://127.0.0.1:$port/",
                KNodeHttpRequestOptions(method = "GET", headers = mapOf("Connection" to "close"))
            ) { res ->
                res.readAll().then { http426Def.complete(res.statusCode ?: 0) }
            }
            req.end()
            expect(withTimeout(5_000L) { http426Def.await() }).toBe(426)

            val c = WebSocketClient("ws://127.0.0.1:$port/", options = WebSocketClientOptions(loop = loop))
            activeClients.add(c)
            c.onError {}
            val clientRxText = CompletableDeferred<String>()
            c.onText { if (!clientRxText.isCompleted) clientRxText.complete(it) }
            c.connectAwait()
            val conn = withTimeout(5_000L) { srvConnDef.await() }

            c.sendAwait("hello-typed")
            c.sendAwait(byteArrayOf(1, 2, 3, 4))
            c.ping(byteArrayOf('p'.code.toByte())).await()
            expect(withTimeout(5_000L) { srvTextDef.await() }).toBe("hello-typed")
            expect(withTimeout(5_000L) { srvBinDef.await() }).toBe(4)
            expect(withTimeout(5_000L) { srvPingDef.await() }).toBe("p")

            conn.ping("srv-ping".encodeToByteArray()).await()
            expect(withTimeout(5_000L) { srvPongDef.await() }).toBe("srv-ping")
            conn.sendAwait(KNodeBuffer.from("fragmented-buffer-text"), isBinary = false)
            expect(withTimeout(5_000L) { clientRxText.await() }).toBe("fragmented-buffer-text")

            val connCloseDef = CompletableDeferred<Boolean>()
            conn.onClose { _, _, clean -> if (!connCloseDef.isCompleted) connCloseDef.complete(clean) }
            conn.terminate()
            expect(withTimeout(5_000L) { connCloseDef.await() }).toBe(false)
            expect(conn.readyState).toBe(WsReadyState.CLOSED)
            conn.closeAwait()
            expect.suspending { conn.sendAwait("after-close") }.rejects.toThrow(WsException::class)
        }

        it("rejects unmasked raw TCP frames with PROTOCOL_ERROR and enforces server pingTimeoutMs") {
            val loop = KNodeEventLoop.current()

            // 1. Unmasked raw client frame -> PROTOCOL_ERROR
            val srv = WebSocketServer(WebSocketServerOptions(host = "127.0.0.1", port = 0, closeTimeoutMs = 40L, loop = loop))
            activeServers.add(srv)
            val unmaskedCloseDef = CompletableDeferred<Int>()
            srv.onConnection { cn, _ ->
                cn.onError {}
                cn.onClose { code, _, _ -> if (!unmaskedCloseDef.isCompleted) unmaskedCloseDef.complete(code) }
            }
            val port = srv.listenAwait()
            val raw1 = KNodeNet.connect(KNodeNetConnectOptions(port = port, host = "127.0.0.1"))
            raw1.onError {}
            try {
                val connDef = CompletableDeferred<Unit>()
                val upDef = CompletableDeferred<Unit>()
                raw1.onConnect { connDef.complete(Unit) }
                raw1.onData { buf ->
                    if (!upDef.isCompleted && buf.toString(KNodeBufferEncoding.UTF8).contains("101")) upDef.complete(Unit)
                }
                withTimeout(5_000L) { connDef.await() }
                raw1.write(KNodeBuffer.from("GET / HTTP/1.1\r\nHost: 127.0.0.1\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n\r\n"))
                withTimeout(5_000L) { upDef.await() }
                raw1.write(KNodeBuffer.wrap(WsFrameEncoder.encode(WsFrame(fin = true, opcode = WsOpcode.TEXT, masked = false, payload = "oops".encodeToByteArray()))))
                expect(withTimeout(5_000L) { unmaskedCloseDef.await() }).toBe(WsCloseCode.PROTOCOL_ERROR.code)
            } finally {
                raw1.destroy()
            }

            // 2. Server pingTimeoutMs against silent raw TCP peer
            val hbSrv = WebSocketServer(
                WebSocketServerOptions(
                    host = "127.0.0.1",
                    port = 0,
                    pingIntervalMs = 25L,
                    pingTimeoutMs = 35L,
                    closeTimeoutMs = 30L,
                    loop = loop
                )
            )
            activeServers.add(hbSrv)
            val hbErrDef = CompletableDeferred<Throwable>()
            val hbCloseDef = CompletableDeferred<Boolean>()
            hbSrv.onConnection { cn, _ ->
                cn.onError { if (!hbErrDef.isCompleted) hbErrDef.complete(it) }
                cn.onClose { _, _, clean -> if (!hbCloseDef.isCompleted) hbCloseDef.complete(clean) }
            }
            val hbPort = hbSrv.listenAwait()
            val silentSock = KNodeNet.connect(KNodeNetConnectOptions(port = hbPort, host = "127.0.0.1"))
            silentSock.onError {}
            try {
                val silentUp = CompletableDeferred<Unit>()
                silentSock.onData { buf ->
                    if (!silentUp.isCompleted && buf.toString(KNodeBufferEncoding.UTF8).contains("101")) silentUp.complete(Unit)
                }
                silentSock.onConnect {
                    silentSock.write(KNodeBuffer.from("GET / HTTP/1.1\r\nHost: 127.0.0.1\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n\r\n"))
                }
                withTimeout(5_000L) { silentUp.await() }
                expect(withTimeout(5_000L) { hbErrDef.await() }.message).toContain("ping timeout")
                expect(withTimeout(5_000L) { hbCloseDef.await() }).toBe(false)
            } finally {
                silentSock.destroy()
            }
        }
    }
}
