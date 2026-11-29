package com.nexustools.knode.websockets.server

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeHttpRequestOptions
import com.nexustools.knode.modules.http.KNodeHttp
import com.nexustools.knode.websockets.client.WebSocketClient
import com.nexustools.knode.websockets.client.WebSocketClientOptions
import com.nexustools.knode.websockets.common.WsCloseCode
import com.nexustools.knode.websockets.common.WsDeflateConfig
import com.nexustools.knode.websockets.common.WsReadyState
import kotlinx.coroutines.delay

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
            var serverConnRef: WebSocketConnection? = null
            var clientClosedInfo: Triple<Int, String, Boolean>? = null

            server.onConnection { conn, req ->
                serverConnRef = conn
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

            val clientReceived = ArrayList<Any>()
            var pongData: String? = null
            client.onMessage { msg ->
                clientReceived.add(if (msg.isBinary) msg.asByteArray().toList() else msg.asText())
            }
            client.onPong { buf ->
                pongData = buf.toString(KNodeBufferEncoding.UTF8)
            }
            client.onClose { code, reason, wasClean ->
                clientClosedInfo = Triple(code, reason, wasClean)
            }

            client.connectAwait()
            expect(client.isOpen).toBe(true)
            expect(client.protocol).toBe("v2")

            val largeText = "Compressed-and-fragmented message payload for RFC 7692 + RFC 6455 verification!"
            client.sendAwait(largeText)
            client.sendAwait(byteArrayOf(10, 20, 30, 40))
            client.ping(KNodeBuffer.from("hb-ping"))

            waitCondition(loop, 3_000L) { clientReceived.size >= 2 && pongData != null }

            expect(serverEvents[0]).toBe("proto=v2;header=knode-ws")
            expect(serverEvents).toContain("text:$largeText")
            expect(serverEvents).toContain("bin:4")
            expect(clientReceived[0]).toBe("echo:$largeText")
            expect(clientReceived[1]).toEqual(listOf(40.toByte(), 30.toByte(), 20.toByte(), 10.toByte()))
            expect(pongData).toBe("hb-ping")
            expect(serverConnRef).toBeNotNull()

            client.closeAwait(WsCloseCode.NORMAL_CLOSURE.code, "bye")
            waitCondition(loop, 2_000L) { client.readyState == WsReadyState.CLOSED && serverConnRef?.readyState == WsReadyState.CLOSED }

            expect(clientClosedInfo?.first).toBe(WsCloseCode.NORMAL_CLOSURE.code)
            expect(clientClosedInfo?.second).toBe("bye")
            expect(clientClosedInfo?.third).toBe(true)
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

            val portPromise = httpServer.address()?.port
            expect(portPromise).toBeNull()

            var boundPort = 0
            httpServer.listen(0, "127.0.0.1") {
                boundPort = httpServer.address()?.port ?: 0
            }
            waitCondition(loop, 2_000L) { boundPort > 0 }

            val c1 = WebSocketClient("ws://127.0.0.1:$boundPort/ws", options = WebSocketClientOptions(loop = loop))
            val c2 = WebSocketClient("ws://127.0.0.1:$boundPort/ws", options = WebSocketClientOptions(loop = loop))
            activeClients.add(c1)
            activeClients.add(c2)

            val rx1 = ArrayList<String>()
            val rx2 = ArrayList<String>()
            c1.onText { rx1.add(it) }
            c2.onText { rx2.add(it) }

            c1.connectAwait()
            c2.connectAwait()
            waitCondition(loop, 2_000L) { wss.clients.size == 2 }

            wss.broadcast("room-announcement")
            waitCondition(loop, 2_000L) { rx1.isNotEmpty() && rx2.isNotEmpty() }

            expect(rx1).toEqual(listOf("room-announcement"))
            expect(rx2).toEqual(listOf("room-announcement"))

            var httpResponseBody: String? = null
            val httpReq = KNodeHttp.request(
                url = "http://127.0.0.1:$boundPort/health",
                options = KNodeHttpRequestOptions(method = "GET")
            ) { res ->
                res.readAll().then { buf ->
                    httpResponseBody = buf.toString(KNodeBufferEncoding.UTF8)
                }
            }
            httpReq.end()
            waitCondition(loop, 2_000L) { httpResponseBody != null }
            expect(httpResponseBody).toBe("http:/health")

            httpServer.close().awaitPump(loop)
        }
    }
}

private suspend fun waitCondition(
    loop: KNodeEventLoop,
    timeoutMs: Long,
    predicate: () -> Boolean
) {
    var elapsed = 0L
    while (!predicate() && elapsed < timeoutMs) {
        if (!loop.runOnce()) {
            delay(5)
            elapsed += 5L
        }
    }
    if (!predicate()) {
        throw AssertionError("Timed out after ${timeoutMs}ms waiting for condition")
    }
}

private suspend fun <T> com.nexustools.knode.promise.KNodePromise<T>.awaitPump(loop: KNodeEventLoop): T {
    if (loop.isRunning) return await()
    var done = false
    var value: T? = null
    var failure: Throwable? = null
    then(
        onFulfilled = { v -> value = v; done = true },
        onRejected = { e -> failure = e; done = true }
    )
    while (!done) {
        if (!loop.runOnce()) delay(2)
    }
    failure?.let { throw it }
    @Suppress("UNCHECKED_CAST")
    return value as T
}
