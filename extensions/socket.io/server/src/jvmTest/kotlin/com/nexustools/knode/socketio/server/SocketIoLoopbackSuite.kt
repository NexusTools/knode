package com.nexustools.knode.socketio.server

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.socketio.client.SocketIoClient
import com.nexustools.knode.socketio.client.SocketIoClientOptions
import com.nexustools.knode.socketio.common.SioException
import kotlinx.coroutines.delay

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

            var upgradedTransport: String? = null
            val welcomes = ArrayList<List<Any?>>()
            client.onUpgrade { name -> upgradedTransport = name }
            client.on("welcome") { args -> welcomes.add(args) }

            client.connectAwait()
            expect(client.isConnected).toBe(true)
            expect(client.socketId).toBeNotNull()
            expect(client.engineSocketId).toBeNotNull()

            sioWaitCondition(loop, 4_000L) {
                upgradedTransport == "websocket" && client.activeTransportName == "websocket"
            }
            expect(upgradedTransport).toBe("websocket")

            client.emit("hello", "knode-user")
            sioWaitCondition(loop, 3_000L) { welcomes.isNotEmpty() }
            expect(receivedOnServer).toContain("hello:knode-user")
            expect(welcomes[0]).toEqual(listOf("greetings", "knode-user"))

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

        it("multiplexes namespaces, enforces middleware auth, broadcasts to deduplicated rooms, and handles ack timeouts") {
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
                sock.join("ops")
                sock.join("alerts")
                sock.on("slow-op") { _ ->
                    // Intentionally omit reply to exercise ack timeout
                }
            }

            val defaultSockets = ArrayList<SocketIoServerSocket>()
            server.onConnection { sock ->
                defaultSockets.add(sock)
                sock.on("join-room") { args ->
                    val room = args.firstOrNull()?.toString() ?: return@on
                    sock.join(room)
                }
                sock.on("announce") { args ->
                    sock.to("roomA").to("roomB").except("muted").emit("notice", args.firstOrNull())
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
            sharedClient.connectAwait()
            adminSocket.connectAwait()
            expect(sharedClient.isConnected).toBe(true)
            expect(adminSocket.connected).toBe(true)
            expect(adminConnectedIds).toHaveLength(1)

            // Ack timeout verification
            var timedOut = false
            try {
                adminSocket.timeout(60L).emitWithAckAwait("slow-op", "ping")
            } catch (ex: SioException) {
                timedOut = ex.code == "ERR_SOCKETIO_ACK_TIMEOUT"
            }
            expect(timedOut).toBe(true)

            // Room broadcast + deduplication + except exclusion verification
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
            val peerMutedReceived = ArrayList<Any?>()
            val senderReceived = ArrayList<Any?>()
            sharedClient.on("notice") { args -> senderReceived.add(args.firstOrNull()) }
            peerA.on("notice") { args -> peerAReceived.add(args.firstOrNull()) }
            peerMuted.on("notice") { args -> peerMutedReceived.add(args.firstOrNull()) }

            peerA.connectAwait()
            peerMuted.connectAwait()

            // peerA joins BOTH roomA and roomB (should only receive ONCE!)
            peerA.emit("join-room", "roomA")
            peerA.emit("join-room", "roomB")
            peerMuted.emit("join-room", "roomA")
            peerMuted.emit("join-room", "muted")

            sioWaitCondition(loop, 2_000L) {
                server.sockets.roomManager.members("roomA").size >= 2 &&
                    server.sockets.roomManager.members("muted").isNotEmpty()
            }

            sharedClient.emit("announce", "deploy-ready")
            sioWaitCondition(loop, 2_000L) { peerAReceived.size == 1 }
            // Brief extra drain to ensure no duplicate delivery or muted delivery
            repeat(5) {
                loop.runOnce()
                delay(5)
            }

            expect(peerAReceived).toEqual(listOf("deploy-ready"))
            expect(peerMutedReceived).toHaveLength(0)
            expect(senderReceived).toHaveLength(0)
        }
    }
}

private suspend fun sioWaitCondition(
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
        throw IllegalStateException("Timed out after ${timeoutMs}ms waiting for Socket.IO condition")
    }
}
