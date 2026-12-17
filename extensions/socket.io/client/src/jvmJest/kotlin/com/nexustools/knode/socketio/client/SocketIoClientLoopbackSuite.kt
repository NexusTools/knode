package com.nexustools.knode.socketio.client

import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.modules.net.KNodeNet
import com.nexustools.knode.socketio.common.EioCodec
import com.nexustools.knode.socketio.common.EioPacket
import com.nexustools.knode.socketio.common.EioPacketType
import com.nexustools.knode.socketio.common.OpenPayload
import com.nexustools.knode.socketio.common.SioDecoder
import com.nexustools.knode.socketio.common.SioException
import com.nexustools.knode.socketio.common.SioPacket
import com.nexustools.knode.socketio.common.SioPacketType
import com.nexustools.knode.socketio.common.SioParser
import com.nexustools.knode.websockets.common.WsDecodedEvent
import com.nexustools.knode.websockets.common.WsFrameEncoder
import com.nexustools.knode.websockets.common.WsFrameParser
import com.nexustools.knode.websockets.common.WsHandshakeValidator
import com.nexustools.knode.websockets.common.WsMessageAssembler
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout

private class MiniEngineAndSioServer(
    var failFirstNConnections: Int = 0,
    var stallConnections: Boolean = false
) {
    private var server: KNodeNetServer? = null
    private var connectionsSeen = 0
    val wsSockets = mutableListOf<KNodeNetSocket>()

    suspend fun start(): Int {
        val listening = CompletableDeferred<Int>()
        val srv = KNodeNet.createServer { sock -> handleTcp(sock) }
        server = srv
        srv.onListening { listening.complete(srv.address()?.port ?: 0) }
        srv.listen(KNodeNetListenOptions(port = 0, host = "127.0.0.1"))
        return withTimeout(5_000L) { listening.await() }
    }

    suspend fun stop() {
        for (s in wsSockets) s.destroy()
        wsSockets.clear()
        server?.close()?.await()
        server = null
    }

    fun dropAllWsClients() {
        for (s in wsSockets.toList()) {
            s.destroy()
        }
        wsSockets.clear()
    }

    private fun handleTcp(sock: KNodeNetSocket) {
        var buf = ByteArray(0)
        var wsUpgraded = false
        var wsParser: WsFrameParser? = null
        var wsAssembler: WsMessageAssembler? = null
        val sioDecoder = SioDecoder()

        fun sendWsText(txt: String) {
            sock.write(KNodeBuffer.wrap(WsFrameEncoder.encodeText(txt, masked = false)))
        }

        fun sendWsBinary(bin: ByteArray) {
            sock.write(KNodeBuffer.wrap(WsFrameEncoder.encodeBinary(bin, masked = false)))
        }

        sock.onError {
            sock.destroy()
        }

        fun handleSioPacket(pkt: SioPacket) {
            when (pkt.type) {
                SioPacketType.CONNECT -> {
                    val encoded = SioParser.encodeConnect(pkt.namespace, mapOf("sid" to "srv-${pkt.namespace}"))
                    sendWsText(EioCodec.encodePacketToString(EioPacket.message(encoded.textFrame)))
                }
                SioPacketType.EVENT, SioPacketType.BINARY_EVENT -> {
                    val ev = pkt.eventName() ?: return
                    val args = pkt.eventArgs()
                    if (ev == "echo") {
                        val ackId = pkt.id
                        if (ackId != null) {
                            val ack = SioParser.encodeAck(ackId, args, pkt.namespace)
                            sendWsText(EioCodec.encodePacketToString(EioPacket.message(ack.textFrame)))
                            for (b in ack.binaryAttachments) sendWsBinary(b)
                        } else {
                            val reply = SioParser.encodeEvent("echo_reply", args, pkt.namespace)
                            sendWsText(EioCodec.encodePacketToString(EioPacket.message(reply.textFrame)))
                            for (b in reply.binaryAttachments) sendWsBinary(b)
                        }
                    } else if (ev == "ask_client") {
                        val req = SioParser.encodeEvent("client_op", listOf("payload"), pkt.namespace, ackId = 99)
                        sendWsText(EioCodec.encodePacketToString(EioPacket.message(req.textFrame)))
                    }
                }
                SioPacketType.ACK -> {
                    val reply = SioParser.encodeEvent("client_ack_observed", pkt.dataAsList(), pkt.namespace)
                    sendWsText(EioCodec.encodePacketToString(EioPacket.message(reply.textFrame)))
                }
                else -> Unit
            }
        }

        sock.onData { chunk ->
            val bytes = chunk.toByteArray()
            if (!wsUpgraded) {
                buf += bytes
                val headStr = buf.decodeToString()
                val idx = headStr.indexOf("\r\n\r\n")
                if (idx < 0) return@onData
                if (stallConnections) return@onData

                connectionsSeen++
                if (connectionsSeen <= failFirstNConnections) {
                    sock.write(KNodeBuffer.from("HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\n\r\n"))
                    sock.end()
                    return@onData
                }

                val lines = headStr.substring(0, idx).split("\r\n")
                val method = lines[0].split(' ')[0]
                val headers = linkedMapOf<String, String>()
                for (i in 1 until lines.size) {
                    val c = lines[i].indexOf(':')
                    if (c > 0) headers[lines[i].substring(0, c).trim().lowercase()] = lines[i].substring(c + 1).trim()
                }
                val hs = WsHandshakeValidator.validateClientRequest(method, headers)
                val resp = buildString {
                    append("HTTP/1.1 101 Switching Protocols\r\n")
                    for ((k, v) in hs.responseHeaders) append(k).append(": ").append(v).append("\r\n")
                    append("\r\n")
                }
                sock.write(KNodeBuffer.from(resp))
                wsUpgraded = true
                wsSockets.add(sock)
                wsParser = WsFrameParser(expectMasked = true)
                wsAssembler = WsMessageAssembler()

                val openJson = OpenPayload("eio-1", emptyList(), 20_000L, 20_000L, 1_000_000L).toJson()
                sendWsText(EioCodec.encodePacketToString(EioPacket.text(EioPacketType.OPEN, openJson)))

                val rem = buf.copyOfRange(idx + 4, buf.size)
                if (rem.isNotEmpty()) {
                    for (ev in wsAssembler!!.feed(wsParser!!.feed(rem))) {
                        if (ev is WsDecodedEvent.Text) {
                            val eio = EioCodec.decodePacket(ev.text)
                            sioDecoder.addEnginePacket(eio)?.let(::handleSioPacket)
                        }
                    }
                }
            } else {
                for (ev in wsAssembler!!.feed(wsParser!!.feed(bytes))) {
                    when (ev) {
                        is WsDecodedEvent.Text -> {
                            val eio = EioCodec.decodePacket(ev.text)
                            if (eio.type == EioPacketType.PING) {
                                sendWsText(EioCodec.encodePacketToString(EioPacket.pong(eio.textData)))
                            } else {
                                sioDecoder.addEnginePacket(eio)?.let(::handleSioPacket)
                            }
                        }
                        is WsDecodedEvent.Binary -> {
                            sioDecoder.addEnginePacket(EioPacket.binaryMessage(ev.bytes))?.let(::handleSioPacket)
                        }
                        is WsDecodedEvent.Close -> {
                            sock.write(KNodeBuffer.wrap(WsFrameEncoder.encodeClose(ev.code, ev.reason, masked = false)))
                            sock.end()
                        }
                        else -> Unit
                    }
                }
            }
        }
    }
}

@JestSuite
val socketIoClientLoopbackSuite: JestSuiteNode = jestSuite("SocketIoClientLoopbackSuite") {
    describe("SocketIoClient, SocketIoManager reconnection, and SocketIoClientSocket APIs") {
        it("exercises buffered emit, once, off, onAny, onWithAck, and binary ack callback") {
            val loop = KNodeEventLoop.current()
            val srv = MiniEngineAndSioServer()
            val port = srv.start()
            try {
                val client = SocketIoClient(
                    url = "http://127.0.0.1:$port",
                    options = SocketIoClientOptions(
                        transports = listOf("websocket"),
                        reconnection = false,
                        forceNew = true,
                        loop = loop
                    )
                )

                val anyEvents = mutableListOf<String>()
                val onceCount = intArrayOf(0)
                val onceDef = CompletableDeferred<List<Any?>>()
                val ackObservedDef = CompletableDeferred<List<Any?>>()
                val connectDef = CompletableDeferred<Unit>()

                client.onConnect { if (!connectDef.isCompleted) connectDef.complete(Unit) }
                client.onAny { ev, _ -> anyEvents.add(ev) }
                client.once("echo_reply") { args ->
                    onceCount[0]++
                    if (!onceDef.isCompleted) onceDef.complete(args)
                }
                client.onWithAck("client_op") { args, reply ->
                    reply(listOf("client-ack", args.firstOrNull()))
                }
                client.on("client_ack_observed") { args ->
                    if (!ackObservedDef.isCompleted) ackObservedDef.complete(args)
                }

                // Buffered emit before connect
                client.emit("echo", "queued-before-open")
                client.connectAwait()
                withTimeout(5_000L) { connectDef.await() }

                expect(withTimeout(5_000L) { onceDef.await() }).toEqual(listOf("queued-before-open"))
                // Second emit should not increment once listener
                client.emit("echo", "second")

                // Callback-based emitWithAck with binary
                val cbDef = CompletableDeferred<Pair<Throwable?, List<Any?>>>()
                client.emitWithAck("echo", byteArrayOf(1, 2, 3)) { err, res ->
                    cbDef.complete(err to res)
                }
                val (ackErr, ackRes) = withTimeout(5_000L) { cbDef.await() }
                expect(ackErr).toBeNull()
                expect((ackRes[0] as KNodeBuffer).toByteArray().contentEquals(byteArrayOf(1, 2, 3))).toBe(true)

                // Server -> client ack roundtrip
                client.emit("ask_client")
                expect(withTimeout(5_000L) { ackObservedDef.await() }).toEqual(listOf("client-ack", "payload"))
                expect(onceCount[0]).toBe(1)
                expect(anyEvents).toContain("echo_reply")

                client.off("echo_reply")
                client.disconnect()
                expect(client.isConnected).toBe(false)
                client.dispose()
            } finally {
                srv.stop()
            }
        }

        it("reconnects automatically with exponential backoff and emits reconnect_failed when attempts exhausted", timeoutMs = 15_000L) {
            val loop = KNodeEventLoop.current()
            val srv = MiniEngineAndSioServer(failFirstNConnections = 1)
            val port = srv.start()
            try {
                val client = SocketIoClient(
                    url = "http://127.0.0.1:$port",
                    options = SocketIoClientOptions(
                        transports = listOf("websocket"),
                        reconnection = true,
                        reconnectionAttempts = 3,
                        reconnectionDelayMs = 20L,
                        reconnectionDelayMaxMs = 50L,
                        randomizationFactor = 0.0,
                        forceNew = true,
                        loop = loop
                    )
                )

                val attemptDef = CompletableDeferred<Int>()
                val reconnectDef = CompletableDeferred<Int>()
                val connectedCount = intArrayOf(0)
                val secondConnectDef = CompletableDeferred<Unit>()
                val firstConnectDef = CompletableDeferred<Unit>()

                client.onConnectError { /* expected on transient 503 handshake rejection */ }
                client.onReconnectAttempt { n -> if (!attemptDef.isCompleted) attemptDef.complete(n) }
                client.onReconnect { n -> if (!reconnectDef.isCompleted) reconnectDef.complete(n) }
                client.onConnect {
                    connectedCount[0]++
                    if (connectedCount[0] == 1 && !firstConnectDef.isCompleted) firstConnectDef.complete(Unit)
                    if (connectedCount[0] == 2 && !secondConnectDef.isCompleted) secondConnectDef.complete(Unit)
                }

                client.connect().then { Unit }.catchError { /* transient 503 handled via connect_error & reconnect */ }
                withTimeout(5_000L) { firstConnectDef.await() }
                expect(withTimeout(5_000L) { attemptDef.await() }).toBe(1)
                expect(withTimeout(5_000L) { reconnectDef.await() }).toBe(1)

                // Drop transport and wait for automatic reconnect
                srv.dropAllWsClients()
                withTimeout(5_000L) { secondConnectDef.await() }
                client.dispose()

                // Now test reconnect_failed when server permanently rejects
                val deadSrv = MiniEngineAndSioServer(failFirstNConnections = 100)
                val deadPort = deadSrv.start()
                try {
                    val failClient = SocketIoClient(
                        url = "http://127.0.0.1:$deadPort",
                        options = SocketIoClientOptions(
                            transports = listOf("websocket"),
                            reconnection = true,
                            reconnectionAttempts = 2,
                            reconnectionDelayMs = 15L,
                            reconnectionDelayMaxMs = 20L,
                            randomizationFactor = 0.0,
                            forceNew = true,
                            loop = loop
                        )
                    )
                    val failedDef = CompletableDeferred<Unit>()
                    failClient.onConnectError { /* expected on permanent 503 rejection */ }
                    failClient.onReconnectFailed { if (!failedDef.isCompleted) failedDef.complete(Unit) }
                    failClient.connect().then { Unit }.catchError { /* permanent 503 handled via reconnect_failed */ }
                    withTimeout(5_000L) { failedDef.await() }
                    failClient.dispose()
                } finally {
                    deadSrv.stop()
                }
            } finally {
                srv.stop()
            }
        }

        it("enforces connect timeout when server stalls opening handshake") {
            val loop = KNodeEventLoop.current()
            val srv = MiniEngineAndSioServer(stallConnections = true)
            val port = srv.start()
            try {
                val client = SocketIoClient(
                    url = "http://127.0.0.1:$port",
                    options = SocketIoClientOptions(
                        transports = listOf("websocket"),
                        reconnection = false,
                        timeoutMs = 80L,
                        forceNew = true,
                        loop = loop
                    )
                )
                val errDef = CompletableDeferred<Throwable>()
                client.onConnectError { err -> if (!errDef.isCompleted) errDef.complete(err) }
                client.connect().then { Unit }.catchError { err -> if (!errDef.isCompleted) errDef.complete(err) }
                val err = withTimeout(5_000L) { errDef.await() }
                expect(err.message).toContain("timed out")
                client.dispose()
            } finally {
                srv.stop()
            }
        }
    }
}
