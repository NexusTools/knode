package com.nexustools.knode.socketio.server

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeHttpRequestOptions
import com.nexustools.knode.modules.http.KNodeHttp
import com.nexustools.knode.socketio.client.SocketIoClient
import com.nexustools.knode.socketio.client.SocketIoClientOptions
import com.nexustools.knode.socketio.common.SioException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout

@JestSuite
val socketIoLoopbackSuite: JestSuiteNode = jestSuite("SocketIoLoopbackSuite") {
    describe("Socket.IO v4 loopback over polling, WebSocket upgrade, namespaces, rooms, middleware, and binary acks") {
        val activeServers = ArrayList<SocketIoServer>()
        val activeClients = ArrayList<SocketIoClient>()

        afterEach {
            for (c in activeClients) {
                c.dispose()
            }
            activeClients.clear()
            for (s in activeServers) {
                s.closeAwait()
            }
            activeServers.clear()
        }

        it("connects via HTTP polling, upgrades seamlessly to WebSocket, and exchanges binary events & acks") {
            val loop = KNodeEventLoop.current()
            val server = SocketIoServer(
                SocketIoServerOptions(
                    host = "127.0.0.1",
                    port = 0,
                    pingIntervalMs = 5_000L,
                    pingTimeoutMs = 5_000L,
                    loop = loop
                )
            )
            activeServers.add(server)

            val receivedOnServer = ArrayList<String>()
            server.onConnection { socket ->
                socket.on("hello") { args ->
                    receivedOnServer.add("hello:${args.firstOrNull()}")
                    socket.emit("welcome", "greetings", args.firstOrNull())
                }
                socket.onWithAck("upload") { args, reply ->
                    @Suppress("UNCHECKED_CAST")
                    val map = args.firstOrNull() as? Map<String, Any?>
                    val blob = map?.get("blob") as? KNodeBuffer
                    val size = blob?.length ?: -1
                    reply(listOf("stored", size.toLong(), KNodeBuffer.from("receipt-$size")))
                }
            }

            val port = server.listenAwait()
            expect(port).toBeGreaterThan(0)

            val client = SocketIoClient(
                url = "http://127.0.0.1:$port",
                options = SocketIoClientOptions(
                    transports = listOf("polling", "websocket"),
                    upgrade = true,
                    forceNew = true,
                    loop = loop
                )
            )
            activeClients.add(client)

            val upgradedDef = CompletableDeferred<String>()
            val welcomeDef = CompletableDeferred<List<Any?>>()
            client.onUpgrade { name -> if (!upgradedDef.isCompleted) upgradedDef.complete(name) }
            client.on("welcome") { args -> if (!welcomeDef.isCompleted) welcomeDef.complete(args) }

            client.connectAwait()
            expect(client.isConnected).toBe(true)
            expect(client.socketId).toBeNotNull()
            expect(client.engineSocketId).toBeNotNull()

            expect(withTimeout(5_000L) { upgradedDef.await() }).toBe("websocket")
            expect(client.activeTransportName).toBe("websocket")

            client.emit("hello", "knode-user")
            expect(withTimeout(5_000L) { welcomeDef.await() }).toEqual(listOf("greetings", "knode-user"))
            expect(receivedOnServer).toContain("hello:knode-user")

            val binaryIn = byteArrayOf(1, 2, 3, 4, 5, 6)
            val ackResult = client.emitWithAckAwait(
                "upload",
                mapOf("blob" to binaryIn),
                timeoutMs = 3_000L
            )
            expect(ackResult[0]).toBe("stored")
            expect(ackResult[1]).toBe(6L)
            expect((ackResult[2] as KNodeBuffer)).toEqual(KNodeBuffer.from("receipt-6"))
        }

        it("supports HTTP long-polling only transport (upgrade=false) cleanly") {
            val loop = KNodeEventLoop.current()
            val server = SocketIoServer(SocketIoServerOptions(host = "127.0.0.1", port = 0, loop = loop))
            activeServers.add(server)

            server.onConnection { socket ->
                socket.onWithAck("sum") { args, reply ->
                    val a = (args[0] as Number).toLong()
                    val b = (args[1] as Number).toLong()
                    reply(listOf(a + b))
                }
            }

            val port = server.listenAwait()
            val client = SocketIoClient(
                url = "http://127.0.0.1:$port",
                options = SocketIoClientOptions(
                    transports = listOf("polling"),
                    upgrade = false,
                    forceNew = true,
                    loop = loop
                )
            )
            activeClients.add(client)

            client.connectAwait()
            expect(client.activeTransportName).toBe("polling")

            val result = client.emitWithAckAwait("sum", 19, 23, timeoutMs = 3_000L)
            expect(result).toEqual(listOf(42L))
        }

        it("multiplexes namespaces, enforces middleware auth, broadcasts to deduplicated rooms, and exercises ServerSocket + BroadcastOperator") {
            val loop = KNodeEventLoop.current()
            val server = SocketIoServer(SocketIoServerOptions(host = "127.0.0.1", port = 0, loop = loop))
            activeServers.add(server)

            val adminNs = server.of("/admin")
            adminNs.use { socket, next ->
                val token = socket.handshake.auth["token"] as? String
                if (token == "secret-admin") {
                    next(null)
                } else {
                    next(SioException("Invalid admin token", code = "ERR_AUTH"))
                }
            }

            val adminConnectedIds = ArrayList<String>()
            adminNs.onConnection { sock ->
                adminConnectedIds.add(sock.id)
                sock.join(listOf("ops", "alerts"))
                sock.data["role"] = "superadmin"
                sock.on("slow-op") { _ ->
                    // Intentionally omit reply to exercise ack timeout
                }
            }

            val roomAJoined = CompletableDeferred<Unit>()
            val mutedJoined = CompletableDeferred<Unit>()
            val serverAckObserved = CompletableDeferred<List<Any?>>()
            val disconnectedReasons = ArrayList<String>()

            server.onConnection { sock ->
                sock.onDisconnecting { reason -> disconnectedReasons.add("disconnecting:$reason") }
                sock.onDisconnect { reason -> disconnectedReasons.add("disconnect:$reason") }
                sock.on("join-room") { args ->
                    val room = args.firstOrNull()?.toString() ?: return@on
                    sock.join(room)
                    if (server.sockets.roomManager.members("roomA").size >= 2 && !roomAJoined.isCompleted) {
                        roomAJoined.complete(Unit)
                    }
                    if (server.sockets.roomManager.members("muted").isNotEmpty() && !mutedJoined.isCompleted) {
                        mutedJoined.complete(Unit)
                    }
                }
                sock.on("announce") { args ->
                    sock.to("roomA").to("roomB").except("muted").emit("notice", args.firstOrNull())
                }
                sock.on("trigger-server-ack") {
                    sock.emitWithAck("client-ping", "hi") { _, res ->
                        if (!serverAckObserved.isCompleted) serverAckObserved.complete(res)
                    }
                }
            }

            val port = server.listenAwait()

            // Verify middleware rejects unauthorized /admin connection with connect_error
            val badClient = SocketIoClient(
                url = "http://127.0.0.1:$port/admin",
                options = SocketIoClientOptions(
                    transports = listOf("websocket"),
                    auth = mapOf("token" to "wrong"),
                    reconnection = false,
                    forceNew = true,
                    loop = loop
                )
            )
            activeClients.add(badClient)

            var connectErrorMsg: String? = null
            badClient.onConnectError { err -> connectErrorMsg = err.message }
            var threwAuth = false
            try {
                badClient.connectAwait()
            } catch (err: SioException) {
                threwAuth = true
                connectErrorMsg = err.message
            }
            expect(threwAuth).toBe(true)
            expect(connectErrorMsg).toContain("Invalid admin token")

            // Verify multiplexed default + authorized /admin over a single shared SocketIoClient manager
            val sharedClient = SocketIoClient(
                url = "http://127.0.0.1:$port",
                options = SocketIoClientOptions(
                    transports = listOf("websocket"),
                    reconnection = false,
                    forceNew = true,
                    loop = loop
                )
            )
            activeClients.add(sharedClient)

            val adminSocket = sharedClient.socket("/admin", auth = mapOf("token" to "secret-admin"))
            sharedClient.onWithAck("client-ping") { args, reply ->
                reply(listOf("pong", args.firstOrNull()))
            }
            sharedClient.connectAwait()
            adminSocket.connectAwait()
            expect(sharedClient.isConnected).toBe(true)
            expect(adminSocket.connected).toBe(true)
            expect(adminConnectedIds).toHaveLength(1)
            expect(adminNs.allSockets()).toHaveLength(1)
            expect(adminNs.fetchSockets()).toHaveLength(1)

            // Server -> Client ack roundtrip
            sharedClient.emit("trigger-server-ack")
            expect(withTimeout(5_000L) { serverAckObserved.await() }).toEqual(listOf("pong", "hi"))

            // Ack timeout verification
            var timedOut = false
            try {
                adminSocket.timeout(60L).emitWithAckAwait("slow-op", "ping")
            } catch (ex: SioException) {
                timedOut = ex.code == "ERR_SOCKETIO_ACK_TIMEOUT"
            }
            expect(timedOut).toBe(true)

            // Room broadcast + deduplication + except exclusion + bulk BroadcastOperator ops
            val peerA = SocketIoClient(
                url = "http://127.0.0.1:$port",
                options = SocketIoClientOptions(transports = listOf("websocket"), forceNew = true, loop = loop)
            )
            val peerMuted = SocketIoClient(
                url = "http://127.0.0.1:$port",
                options = SocketIoClientOptions(transports = listOf("websocket"), forceNew = true, loop = loop)
            )
            activeClients.add(peerA)
            activeClients.add(peerMuted)

            val peerAReceived = ArrayList<Any?>()
            val peerADef = CompletableDeferred<Unit>()
            val peerMutedReceived = ArrayList<Any?>()
            val senderReceived = ArrayList<Any?>()
            sharedClient.on("notice") { args -> senderReceived.add(args.firstOrNull()) }
            peerA.on("notice") { args ->
                peerAReceived.add(args.firstOrNull())
                if (!peerADef.isCompleted) peerADef.complete(Unit)
            }
            peerMuted.on("notice") { args -> peerMutedReceived.add(args.firstOrNull()) }

            peerA.connectAwait()
            peerMuted.connectAwait()

            // peerA joins BOTH roomA and roomB (should only receive ONCE!)
            peerA.emit("join-room", "roomA")
            peerA.emit("join-room", "roomB")
            peerMuted.emit("join-room", "roomA")
            peerMuted.emit("join-room", "muted")

            withTimeout(5_000L) {
                roomAJoined.await()
                mutedJoined.await()
            }

            // Verify BroadcastOperator fetchSockets / socketsJoin / socketsLeave / disconnectSockets
            expect(server.to("roomA").except("muted").fetchSockets()).toHaveLength(1)
            server.sockets.socketsJoin("global-room")
            expect(server.sockets.roomManager.members("global-room").size).toBeGreaterThanOrEqual(3)
            server.sockets.socketsLeave("global-room")
            expect(server.sockets.roomManager.members("global-room")).toHaveLength(0)

            sharedClient.emit("announce", "deploy-ready")
            withTimeout(5_000L) { peerADef.await() }

            // Use a quick server->peerA ack roundtrip to ensure all pending frames on peerMuted/sender are flushed too
            peerA.emit("join-room", "flush-check")
            expect(peerAReceived).toEqual(listOf("deploy-ready"))
            expect(peerMutedReceived).toHaveLength(0)
            expect(senderReceived).toHaveLength(0)

            val adminDisconnected = CompletableDeferred<String>()
            adminSocket.onDisconnect { r -> if (!adminDisconnected.isCompleted) adminDisconnected.complete(r) }
            adminNs.disconnectSockets(closeTransport = false)
            expect(withTimeout(5_000L) { adminDisconnected.await() }).toBe("io server disconnect")
        }

        it("returns Engine.IO HTTP error codes for unknown sid, bad EIO version, unknown transport, CORS OPTIONS, 413, and 405", timeoutMs = 15_000L) {
            val loop = KNodeEventLoop.current()
            val server = SocketIoServer(
                SocketIoServerOptions(
                    host = "127.0.0.1",
                    port = 0,
                    corsAllowOrigin = "*",
                    maxHttpBufferSize = 32L,
                    loop = loop
                )
            )
            activeServers.add(server)
            val port = server.listenAwait()

            suspend fun httpCall(
                method: String,
                path: String,
                body: String? = null,
                headers: Map<String, String> = emptyMap()
            ): Triple<Int, Map<String, String>, String> {
                val resDef = CompletableDeferred<Triple<Int, Map<String, String>, String>>()
                val req = KNodeHttp.request(
                    url = "http://127.0.0.1:$port$path",
                    options = KNodeHttpRequestOptions(method = method, headers = headers)
                ) { res ->
                    res.readAll().then { buf ->
                        resDef.complete(Triple(res.statusCode ?: 0, res.headers, buf.toString(KNodeBufferEncoding.UTF8)))
                    }
                }
                if (body != null) req.end(KNodeBuffer.from(body)) else req.end()
                return withTimeout(5_000L) { resDef.await() }
            }

            // CORS preflight OPTIONS
            val optRes = httpCall("OPTIONS", "/socket.io/?EIO=4&transport=polling", headers = mapOf("Origin" to "https://app.local"))
            expect(optRes.first).toBe(204)
            expect(optRes.second["access-control-allow-origin"]).toBe("https://app.local")

            // Unmatched path -> 404
            expect(httpCall("GET", "/other").first).toBe(404)
            // Bad EIO version -> 400 code 5
            val badEio = httpCall("GET", "/socket.io/?EIO=3&transport=polling")
            expect(badEio.first).toBe(400)
            expect(badEio.third).toContain("\"code\":5")
            // Unknown transport -> 400 code 0
            val badTrans = httpCall("GET", "/socket.io/?EIO=4&transport=carrier")
            expect(badTrans.first).toBe(400)
            expect(badTrans.third).toContain("\"code\":0")
            // Unknown sid on GET & POST -> 400 code 1
            expect(httpCall("GET", "/socket.io/?EIO=4&transport=polling&sid=unknown").third).toContain("\"code\":1")
            expect(httpCall("POST", "/socket.io/?EIO=4&transport=polling", body = "4hi").third).toContain("\"code\":1")
            expect(httpCall("POST", "/socket.io/?EIO=4&transport=polling&sid=unknown", body = "4hi").third).toContain("\"code\":1")
            // Unsupported method -> 405
            expect(httpCall("DELETE", "/socket.io/?EIO=4&transport=polling").first).toBe(405)

            // Valid GET open -> get sid -> POST > 32 bytes -> 413; malformed POST -> 400 code 2
            val openRes = httpCall("GET", "/socket.io/?EIO=4&transport=polling")
            expect(openRes.first).toBe(200)
            val sid = Regex("\"sid\":\"([^\"]+)\"").find(openRes.third)!!.groupValues[1]
            expect(httpCall("POST", "/socket.io/?EIO=4&transport=polling&sid=$sid", body = "X".repeat(64)).first).toBe(413)
            val badBatch = httpCall("POST", "/socket.io/?EIO=4&transport=polling&sid=$sid", body = "9bad")
            expect(badBatch.first).toBe(400)
            expect(badBatch.third).toContain("\"code\":2")

            // Overlapping polling GET preempts previous poll with NOOP ("6"), POST ping ("2") accepted, POST close ("1") closes session
            val poll1Async = CompletableDeferred<String>()
            val req1 = KNodeHttp.request(
                url = "http://127.0.0.1:$port/socket.io/?EIO=4&transport=polling&sid=$sid",
                options = KNodeHttpRequestOptions(method = "GET")
            ) { res ->
                res.readAll().then { buf -> poll1Async.complete(buf.toString(KNodeBufferEncoding.UTF8)) }
            }
            req1.end()
            val poll2Async = CompletableDeferred<Int>()
            val req2 = KNodeHttp.request(
                url = "http://127.0.0.1:$port/socket.io/?EIO=4&transport=polling&sid=$sid",
                options = KNodeHttpRequestOptions(method = "GET")
            ) { res ->
                res.readAll().then { poll2Async.complete(res.statusCode ?: 0) }
            }
            req2.end()
            expect(withTimeout(5_000L) { poll1Async.await() }).toBe("6")
            expect(httpCall("POST", "/socket.io/?EIO=4&transport=polling&sid=$sid", body = "2").first).toBe(200)
            expect(httpCall("POST", "/socket.io/?EIO=4&transport=polling&sid=$sid", body = "1").first).toBe(200)
            expect(withTimeout(5_000L) { poll2Async.await() }).toBe(200)
            expect(httpCall("GET", "/socket.io/?EIO=4&transport=polling&sid=$sid").third).toContain("\"code\":1")
        }

        it("covers SocketIoServerSocket once, off, onAny, send, broadcast/inRoom/leave, ack timeout, and disconnect(closeTransport=true)", timeoutMs = 15_000L) {
            val loop = KNodeEventLoop.current()
            val server = SocketIoServer(
                SocketIoServerOptions(
                    host = "127.0.0.1",
                    port = 0,
                    pingIntervalMs = 5_000L,
                    pingTimeoutMs = 5_000L,
                    loop = loop
                )
            )
            activeServers.add(server)

            val anyEvents = ArrayList<String>()
            var onceHits = 0
            var offHits = 0
            val disconnectingReasons = ArrayList<String>()
            val disconnectedReasons = ArrayList<String>()
            val serverReadyDef = CompletableDeferred<SocketIoServerSocket>()

            server.onConnection { sock ->
                if (!serverReadyDef.isCompleted) serverReadyDef.complete(sock)
                sock.once("ping-once") { onceHits++ }
                sock.on("ping-off") { offHits++ }
                sock.off("ping-off")
                sock.onAny { ev, _ -> anyEvents.add(ev) }
                sock.join(listOf("r1", "r2"))
                sock.leave("r2")
                sock.onDisconnecting { reason -> disconnectingReasons.add(reason) }
                sock.onDisconnect { reason -> disconnectedReasons.add(reason) }
            }

            val port = server.listenAwait()
            val c1 = SocketIoClient(
                "http://127.0.0.1:$port",
                SocketIoClientOptions(transports = listOf("websocket"), reconnection = false, forceNew = true, loop = loop)
            )
            val c2 = SocketIoClient(
                "http://127.0.0.1:$port",
                SocketIoClientOptions(transports = listOf("websocket"), reconnection = false, forceNew = true, loop = loop)
            )
            activeClients.add(c1)
            activeClients.add(c2)
            c1.onError {}
            c2.onError {}

            val c1MsgDef = CompletableDeferred<String>()
            val c2CastDef = CompletableDeferred<String>()
            val c1CastCount = ArrayList<String>()
            c1.on("message") { args -> if (!c1MsgDef.isCompleted) c1MsgDef.complete(args.firstOrNull().toString()) }
            c1.on("cast") { args -> c1CastCount.add(args.firstOrNull().toString()) }
            c2.on("cast") { args -> if (!c2CastDef.isCompleted) c2CastDef.complete(args.firstOrNull().toString()) }

            c1.connectAwait()
            val srvSock1 = withTimeout(5_000L) { serverReadyDef.await() }
            c2.connectAwait()

            // Server emit("message"), broadcast.emit(), inRoom().emit(), once/off/onAny
            srvSock1.emit("message", "direct-msg")
            expect(withTimeout(5_000L) { c1MsgDef.await() }).toBe("direct-msg")

            c1.emit("ping-once", "a")
            c1.emit("ping-once", "b")
            c1.emit("ping-off", "x")
            srvSock1.broadcast.emit("cast", "from-srv1")
            expect(withTimeout(5_000L) { c2CastDef.await() }).toBe("from-srv1")
            expect(c1CastCount).toHaveLength(0)

            val roomEventDef = CompletableDeferred<String>()
            c1.on("room-note") { args -> if (!roomEventDef.isCompleted) roomEventDef.complete(args.firstOrNull().toString()) }
            expect(srvSock1.rooms.contains("r1")).toBe(true)
            expect(srvSock1.rooms.contains("r2")).toBe(false)
            server.sockets.inRoom("r1").emit("room-note", "only-r1")
            expect(withTimeout(5_000L) { roomEventDef.await() }).toBe("only-r1")

            var srvAckTimedOut = false
            try {
                srvSock1.emitWithAckAwait("no-client-handler", "q", timeoutMs = 40L)
            } catch (ex: SioException) {
                srvAckTimedOut = ex.code == "ERR_SOCKETIO_ACK_TIMEOUT"
            }
            expect(srvAckTimedOut).toBe(true)

            expect(onceHits).toBe(1)
            expect(offHits).toBe(0)
            expect(anyEvents.contains("ping-once")).toBe(true)

            val c1Disc = CompletableDeferred<String>()
            c1.onDisconnect { r -> if (!c1Disc.isCompleted) c1Disc.complete(r) }
            srvSock1.disconnect(closeTransport = true)
            expect(withTimeout(5_000L) { c1Disc.await() }).toBe("io server disconnect")
            expect(disconnectingReasons).toEqual(listOf("server namespace disconnect"))
            expect(disconnectedReasons).toEqual(listOf("server namespace disconnect"))
        }
    }
}
