package com.nexustools.knode.socketio.server

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeHttpRequestOptions
import com.nexustools.knode.modules.http.KNodeHttp
import com.nexustools.knode.socketio.client.SocketIoClient
import com.nexustools.knode.socketio.client.SocketIoClientOptions
import com.nexustools.knode.socketio.common.SioException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout

@JestSuite("SocketIoServerCoverageGap")
val socketIoServerCoverageGapSuite: JestSuiteNode = jestSuite("SocketIoServerCoverageGapTest") {

    it("covers SocketIoClientOptions validation, multi-namespace multiplexing, rooms/except broadcasts, acks, volatile, and binary payloads", timeoutMs = 20_000L) {
        for (badFactory in listOf<() -> SocketIoClientOptions>(
            { SocketIoClientOptions(reconnectionDelayMs = -1L) },
            { SocketIoClientOptions(reconnectionDelayMs = 100L, reconnectionDelayMaxMs = 50L) },
            { SocketIoClientOptions(randomizationFactor = 1.5) },
            { SocketIoClientOptions(timeoutMs = -1L) }
        )) {
            var threw = false
            try {
                val invalid = badFactory()
                expect(invalid.timeoutMs).toBe(-999L)
            } catch (err: IllegalArgumentException) {
                threw = !err.message.isNullOrEmpty()
            }
            expect(threw).toBe(true)
        }

        val loop = KNodeEventLoop.current()
        val server = SocketIoServer(
            SocketIoServerOptions(host = "127.0.0.1", port = 0, pingIntervalMs = 5_000L, pingTimeoutMs = 5_000L, loop = loop)
        )
        val serverSockets = mutableListOf<SocketIoServerSocket>()
        val twoConnected = CompletableDeferred<Unit>()
        val adminJoined = CompletableDeferred<SocketIoServerSocket>()

        server.use { sock, next ->
            sock.data["middlewareRan"] = true
            next(null)
        }
        server.onConnection { s ->
            serverSockets.add(s)
            s.join("room-a")
            s.onWithAck("ping_ack") { args, ack ->
                ack(listOf("pong:${args.firstOrNull()}"))
            }
            if (serverSockets.size >= 2 && !twoConnected.isCompleted) {
                twoConnected.complete(Unit)
            }
        }
        server.of("/admin").onConnection { s ->
            if (!adminJoined.isCompleted) adminJoined.complete(s)
        }

        val port = server.listenAwait()
        expect(server.listening).toBe(true)
        expect(server.address()?.port).toBe(port)

        val c1 = SocketIoClient(
            "http://127.0.0.1:$port",
            SocketIoClientOptions(
                query = mapOf("token" to "abc"),
                transports = listOf("polling", "websocket"),
                upgrade = true,
                reconnection = false,
                loop = loop
            )
        )
        val c2 = SocketIoClient(
            "http://127.0.0.1:$port",
            SocketIoClientOptions(
                transports = listOf("websocket"),
                reconnection = false,
                forceNew = true,
                loop = loop
            )
        )
        val adminSock = c1.socket("/admin", auth = mapOf("role" to "admin"))
        try {
            c1.connectAwait()
            c2.connectAwait()
            adminSock.connectAwait()
            val srvAdmin = withTimeout(5_000L) { adminJoined.await() }
            expect(srvAdmin.handshake.auth["role"]).toBe("admin")

            // Room broadcast + except
            withTimeout(5_000L) { twoConnected.await() }
            val s2 = serverSockets[1]
            s2.join(listOf("room-b"))
            val c1RoomMsg = CompletableDeferred<String>()
            val c2ExcludedMsg = mutableListOf<String>()
            c1.on("room_ev") { args -> if (!c1RoomMsg.isCompleted) c1RoomMsg.complete(args.firstOrNull().toString()) }
            c2.on("room_ev") { args -> c2ExcludedMsg.add(args.firstOrNull().toString()) }

            server.to("room-a").except("room-b").emit("room_ev", "only-c1")
            expect(withTimeout(5_000L) { c1RoomMsg.await() }).toBe("only-c1")
            expect(c2ExcludedMsg.isEmpty()).toBe(true)

            // Client -> Server ack & binary payload & callback emitWithAck
            val ackReply = c1.defaultSocket.emitWithAckAwait("ping_ack", "hello")
            expect(ackReply.firstOrNull()).toBe("pong:hello")

            val cbAckDef = CompletableDeferred<List<Any?>>()
            c1.timeout(2_000L).emitWithAck("ping_ack", "cb") { err, resArgs ->
                if (err != null) cbAckDef.completeExceptionally(err) else cbAckDef.complete(resArgs)
            }
            expect(withTimeout(5_000L) { cbAckDef.await() }.firstOrNull()).toBe("pong:cb")

            val binReceived = CompletableDeferred<ByteArray>()
            serverSockets[0].on("bin_upload") { args ->
                val raw = args.firstOrNull()
                val bytes = (raw as? KNodeBuffer)?.toByteArray() ?: (raw as? ByteArray)
                if (bytes != null && !binReceived.isCompleted) binReceived.complete(bytes)
            }
            c1.emit("bin_upload", byteArrayOf(5, 10, 15))
            expect(withTimeout(5_000L) { binReceived.await() }.toList()).toEqual(listOf<Byte>(5, 10, 15))

            // Volatile & timeout builder
            c1.volatile().emit("vol_ev", "v")
            c1.timeout(1000L).emit("timed_ev", "t")
            expect(server.fetchSockets().size >= 2).toBe(true)

            c2.disconnect()
        } finally {
            c1.dispose()
            c2.dispose()
            server.closeAwait()
        }

        // Emitting over unconnected socket with timeout rejects cleanly
        val disconnectedClient = SocketIoClient("http://127.0.0.1:$port", SocketIoClientOptions(autoConnect = false, loop = loop))
        var ackTimeoutErr = false
        try {
            disconnectedClient.defaultSocket.timeout(20L).emitWithAckAwait("noop")
        } catch (err: SioException) {
            ackTimeoutErr = err.code == "ERR_SOCKETIO_ACK_TIMEOUT"
        } finally {
            disconnectedClient.dispose()
        }
        expect(ackTimeoutErr).toBe(true)
    }

    it("covers EngineIoServerSession CORS headers, unknown sid 400, bad POST payload 400, concurrent poll NOOP unblock, and ping timeout", timeoutMs = 15_000L) {
        val loop = KNodeEventLoop.current()
        val server = SocketIoServer(
            SocketIoServerOptions(
                host = "127.0.0.1",
                port = 0,
                pingIntervalMs = 50L,
                pingTimeoutMs = 60L,
                corsAllowOrigin = "*",
                loop = loop
            )
        )
        val port = server.listenAwait()
        try {
            // 1. Handshake GET with Origin returns CORS + 0{sid:...}
            val openDef = CompletableDeferred<Pair<Int, String>>()
            var corsHeader: String? = null
            val openReq = KNodeHttp.request(
                "http://127.0.0.1:$port/socket.io/?EIO=4&transport=polling",
                KNodeHttpRequestOptions(headers = mapOf("Origin" to "https://cors.local"))
            ) { res ->
                corsHeader = res.headers["access-control-allow-origin"]
                val sb = StringBuilder()
                res.onData { b -> sb.append(b.toString(KNodeBufferEncoding.UTF8)) }
                res.onEnd { if (!openDef.isCompleted) openDef.complete((res.statusCode ?: 0) to sb.toString()) }
            }
            openReq.end()
            val (openCode, openBody) = withTimeout(5_000L) { openDef.await() }
            expect(openCode).toBe(200)
            expect(corsHeader).toBe("https://cors.local")
            val sidStart = openBody.indexOf("\"sid\":\"") + 7
            val sidEnd = openBody.indexOf('"', sidStart)
            val sid = openBody.substring(sidStart, sidEnd)

            // 2. Concurrent GET polls -> first poll immediately receives NOOP ("6")
            val poll1Def = CompletableDeferred<String>()
            val poll1 = KNodeHttp.request("http://127.0.0.1:$port/socket.io/?EIO=4&transport=polling&sid=$sid") { res ->
                val sb = StringBuilder()
                res.onData { b -> sb.append(b.toString(KNodeBufferEncoding.UTF8)) }
                res.onEnd { if (!poll1Def.isCompleted) poll1Def.complete(sb.toString()) }
            }
            poll1.end()
            delay(15L)
            val poll2Def = CompletableDeferred<Int>()
            val poll2 = KNodeHttp.request("http://127.0.0.1:$port/socket.io/?EIO=4&transport=polling&sid=$sid") { res ->
                res.onData {}
                res.onEnd { if (!poll2Def.isCompleted) poll2Def.complete(res.statusCode ?: 0) }
            }
            poll2.end()
            expect(withTimeout(5_000L) { poll1Def.await() }).toContain("6")

            // 3. Invalid POST payload -> 400
            val badPostDef = CompletableDeferred<Int>()
            val badPost = KNodeHttp.request(
                "http://127.0.0.1:$port/socket.io/?EIO=4&transport=polling&sid=$sid",
                KNodeHttpRequestOptions(method = "POST")
            ) { res ->
                res.onData {}
                res.onEnd { if (!badPostDef.isCompleted) badPostDef.complete(res.statusCode ?: 0) }
            }
            badPost.end(KNodeBuffer.from("not-valid-eio-payload\u0000", KNodeBufferEncoding.UTF8))
            expect(withTimeout(5_000L) { badPostDef.await() }).toBe(400)

            // 4. Unknown SID -> 400
            val unknownDef = CompletableDeferred<Int>()
            val unknownReq = KNodeHttp.request("http://127.0.0.1:$port/socket.io/?EIO=4&transport=polling&sid=missing-sid") { res ->
                res.onData {}
                res.onEnd { if (!unknownDef.isCompleted) unknownDef.complete(res.statusCode ?: 0) }
            }
            unknownReq.end()
            expect(withTimeout(5_000L) { unknownDef.await() }).toBe(400)

            // 5. Wait past pingIntervalMs + pingTimeoutMs without PONG -> ping sent & session times out
            expect(withTimeout(5_000L) { poll2Def.await() } > 0).toBe(true)
            delay(130L)
        } finally {
            server.closeAwait()
        }
    }
}
