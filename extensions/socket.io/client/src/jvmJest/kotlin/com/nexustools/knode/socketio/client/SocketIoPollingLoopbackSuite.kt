package com.nexustools.knode.socketio.client

import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.modules.crypto.KNodeCrypto
import com.nexustools.knode.modules.net.KNodeNet
import com.nexustools.knode.modules.tls.KNodeTls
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

private suspend fun generatePollingTestCert(commonName: String = "localhost"): Pair<String, String> {
    val kp = KNodeCrypto.generateKeyPair("rsa", KNodeKeyPairOptions(modulusLength = 2048)).await()
    fun extractDer(pem: String): ByteArray {
        val b64 = pem.replace("\r\n", "\n").lineSequence()
            .filter { !it.startsWith("-----") && it.isNotBlank() }
            .joinToString("")
        return KNodeBuffer.from(b64, KNodeBufferEncoding.BASE64).toByteArray()
    }
    fun tlv(tag: Int, content: ByteArray): ByteArray {
        val len = content.size
        val lb = when {
            len < 128 -> byteArrayOf(len.toByte())
            len < 256 -> byteArrayOf(0x81.toByte(), len.toByte())
            else -> byteArrayOf(0x82.toByte(), (len ushr 8).toByte(), len.toByte())
        }
        val out = ByteArray(1 + lb.size + len)
        out[0] = tag.toByte()
        lb.copyInto(out, 1)
        content.copyInto(out, 1 + lb.size)
        return out
    }
    val spkiDer = extractDer(kp.publicKeyPem)
    val algSha256Rsa = tlv(0x30, tlv(0x06, byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B)) + byteArrayOf(0x05, 0x00))
    val version = tlv(0xA0, byteArrayOf(0x02, 0x01, 0x02))
    val serial = tlv(0x02, byteArrayOf(0x01, 0x77, 0x88.toByte(), 0x99.toByte()))
    val rdnCn = tlv(0x31, tlv(0x30, tlv(0x06, byteArrayOf(0x55, 0x04, 0x03)) + tlv(0x0C, commonName.encodeToByteArray())))
    val name = tlv(0x30, rdnCn)
    val validity = tlv(0x30, tlv(0x17, "250101000000Z".encodeToByteArray()) + tlv(0x17, "350101000000Z".encodeToByteArray()))
    val sanVal = tlv(0x30, tlv(0x82, commonName.encodeToByteArray()) + tlv(0x87, byteArrayOf(127, 0, 0, 1)))
    val sanExt = tlv(0x30, tlv(0x06, byteArrayOf(0x55, 0x1D, 0x11)) + tlv(0x04, sanVal))
    val basicConstraints = tlv(0x30, tlv(0x06, byteArrayOf(0x55, 0x1D, 0x13)) + tlv(0x01, byteArrayOf(0xFF.toByte())) + tlv(0x04, tlv(0x30, byteArrayOf(0x01, 0x01, 0xFF.toByte()))))
    val exts = tlv(0xA3, tlv(0x30, basicConstraints + sanExt))
    val tbs = tlv(0x30, version + serial + algSha256Rsa + name + validity + name + spkiDer + exts)
    val sig = KNodeCrypto.sign("sha256", KNodeBuffer.wrap(tbs), kp.privateKeyPem).toByteArray()
    val certDer = tlv(0x30, tbs + algSha256Rsa + tlv(0x03, byteArrayOf(0x00) + sig))
    val b64 = KNodeBuffer.wrap(certDer).toString(KNodeBufferEncoding.BASE64)
    val certPem = buildString {
        append("-----BEGIN CERTIFICATE-----\n")
        for (i in b64.indices step 64) {
            append(b64, i, minOf(i + 64, b64.length)).append('\n')
        }
        append("-----END CERTIFICATE-----\n")
    }
    return certPem to kp.privateKeyPem
}

private class MiniHttpAndWsEngineServer(
    private val tlsOptions: KNodeTlsOptions? = null,
    private val allowUpgrade: Boolean = true,
    var failGetStatus: Int? = null,
    var failPostStatus: Int? = null,
    var sendCorruptGetBody: Boolean = false
) {
    private var server: KNodeNetServer? = null
    private val activeSocketsLock = Any()
    private val activeSockets = mutableListOf<KNodeNetSocket>()
    private val queuedPackets = ArrayDeque<EioPacket>()
    private var pendingPollSock: KNodeNetSocket? = null
    private var wsSock: KNodeNetSocket? = null
    private var openSent = false
    private var wsProbed = false
    private val sioDecoder = SioDecoder()
    val observedPostPacketCounts = mutableListOf<Int>()
    val disconnectedNamespaces = mutableListOf<String>()

    suspend fun start(): Int {
        val bound = CompletableDeferred<Int>()
        val srv = if (tlsOptions != null) {
            KNodeTls.createServer(tlsOptions) { sock -> handleConnection(sock) }
        } else {
            KNodeNet.createServer { sock -> handleConnection(sock) }
        }
        server = srv
        srv.onListening {
            bound.complete(srv.address()?.port ?: 0)
        }
        srv.listen(KNodeNetListenOptions(port = 0, host = "127.0.0.1"))
        return withTimeout(5_000L) { bound.await() }
    }

    suspend fun stop() {
        val p = pendingPollSock
        pendingPollSock = null
        if (p != null) {
            try {
                writeHttpResponse(p, 200, "OK", EioCodec.encodePacketToString(EioPacket.simple(EioPacketType.CLOSE)))
            } catch (_: Throwable) {
            }
        }
        try {
            wsSock?.destroy()
        } catch (_: Throwable) {
        }
        wsSock = null
        val snapshot = synchronized(activeSocketsLock) {
            val copy = activeSockets.toList()
            activeSockets.clear()
            copy
        }
        for (s in snapshot) {
            try {
                s.destroy()
            } catch (_: Throwable) {
            }
        }
        server?.close()?.await()
        server = null
    }

    private fun writeHttpResponse(sock: KNodeNetSocket, statusCode: Int, reason: String, body: String) {
        val bodyBytes = body.encodeToByteArray()
        val headBytes = "HTTP/1.1 $statusCode $reason\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: ${bodyBytes.size}\r\nConnection: close\r\n\r\n".encodeToByteArray()
        try {
            sock.write(KNodeBuffer.wrap(headBytes + bodyBytes))
            sock.end().catchError {}
        } catch (_: Throwable) {
        }
    }

    private fun handleConnection(sock: KNodeNetSocket) {
        synchronized(activeSocketsLock) {
            activeSockets.add(sock)
        }
        sock.onError {}
        sock.onClose {
            synchronized(activeSocketsLock) {
                activeSockets.remove(sock)
            }
            if (pendingPollSock === sock) pendingPollSock = null
            if (wsSock === sock) wsSock = null
        }

        var buffer = ByteArray(0)
        var headParsed = false
        var method = ""
        var headers = emptyMap<String, String>()
        var expectedBodyLen = 0
        var handled = false
        var wsMode = false
        var wsParser: WsFrameParser? = null
        var wsAssembler: WsMessageAssembler? = null
        var wsUpgraded = false

        fun processWsBytes(bytes: ByteArray) {
            val parser = wsParser ?: return
            val assembler = wsAssembler ?: return
            if (bytes.isEmpty()) return
            for (ev in assembler.feed(parser.feed(bytes))) {
                when (ev) {
                    is WsDecodedEvent.Text -> {
                        val pkt = EioCodec.decodePacket(ev.text)
                        if (!wsUpgraded && pkt.type == EioPacketType.PING && pkt.textData == "probe") {
                            wsProbed = true
                            sock.write(KNodeBuffer.wrap(WsFrameEncoder.encodeText(EioCodec.encodePacketToString(EioPacket.pong("probe")), masked = false)))
                            val poll = pendingPollSock
                            if (poll != null) {
                                pendingPollSock = null
                                writeHttpResponse(poll, 200, "OK", EioCodec.encodePacketToString(EioPacket.simple(EioPacketType.NOOP)))
                            }
                        } else if (!wsUpgraded && pkt.type == EioPacketType.UPGRADE) {
                            wsUpgraded = true
                            wsSock = sock
                            while (queuedPackets.isNotEmpty()) enqueueOutbound(queuedPackets.removeFirst())
                        } else {
                            sioDecoder.addEnginePacket(pkt)?.let(::handleSioPacket)
                        }
                    }
                    is WsDecodedEvent.Binary -> {
                        sioDecoder.addEnginePacket(EioPacket.binaryMessage(ev.bytes))?.let(::handleSioPacket)
                    }
                    is WsDecodedEvent.Close -> {
                        try {
                            sock.write(KNodeBuffer.wrap(WsFrameEncoder.encodeClose(ev.code, ev.reason, masked = false)))
                            sock.end().catchError {}
                        } catch (_: Throwable) {
                        }
                    }
                    else -> Unit
                }
            }
        }

        fun findCrLfCrLf(arr: ByteArray): Int {
            for (i in 0..arr.size - 4) {
                if (arr[i] == 13.toByte() && arr[i + 1] == 10.toByte() && arr[i + 2] == 13.toByte() && arr[i + 3] == 10.toByte()) {
                    return i
                }
            }
            return -1
        }

        sock.onData { chunk ->
            val raw = chunk.toByteArray()
            if (wsMode) {
                processWsBytes(raw)
                return@onData
            }
            buffer += raw
            if (!headParsed) {
                val sep = findCrLfCrLf(buffer)
                if (sep < 0) return@onData
                headParsed = true
                val headText = buffer.copyOfRange(0, sep).decodeToString()
                val lines = headText.split("\r\n")
                method = lines.firstOrNull()?.substringBefore(' ')?.trim().orEmpty()
                val parsedHeaders = LinkedHashMap<String, String>()
                for (i in 1 until lines.size) {
                    val colon = lines[i].indexOf(':')
                    if (colon > 0) {
                        parsedHeaders[lines[i].substring(0, colon).trim().lowercase()] = lines[i].substring(colon + 1).trim()
                    }
                }
                headers = parsedHeaders
                val remainder = buffer.copyOfRange(sep + 4, buffer.size)

                if (headers["upgrade"]?.equals("websocket", ignoreCase = true) == true) {
                    wsMode = true
                    val hs = WsHandshakeValidator.validateClientRequest(method, headers)
                    val resp = buildString {
                        append("HTTP/1.1 101 Switching Protocols\r\n")
                        for ((k, v) in hs.responseHeaders) append(k).append(": ").append(v).append("\r\n")
                        append("\r\n")
                    }
                    sock.write(KNodeBuffer.from(resp))
                    wsParser = WsFrameParser(expectMasked = true)
                    wsAssembler = WsMessageAssembler()
                    processWsBytes(remainder)
                    return@onData
                }

                expectedBodyLen = headers["content-length"]?.toIntOrNull() ?: 0
                buffer = remainder
            }

            if (!handled && buffer.size >= expectedBodyLen) {
                handled = true
                val bodyStr = if (expectedBodyLen > 0) buffer.copyOfRange(0, expectedBodyLen).decodeToString() else ""
                handleHttp(method, bodyStr, sock)
            }
        }
    }

    private fun enqueueOutbound(pkt: EioPacket) {
        val ws = wsSock
        if (ws != null) {
            val bin = pkt.binaryData
            if (bin != null) {
                ws.write(KNodeBuffer.wrap(WsFrameEncoder.encodeBinary(bin, masked = false)))
            } else {
                ws.write(KNodeBuffer.wrap(WsFrameEncoder.encodeText(EioCodec.encodePacketToString(pkt), masked = false)))
            }
            return
        }
        queuedPackets.addLast(pkt)
        val poll = pendingPollSock
        if (poll != null) {
            pendingPollSock = null
            flushPoll(poll)
        }
    }

    private fun flushPoll(sock: KNodeNetSocket) {
        val batch = ArrayList<EioPacket>(queuedPackets.size)
        while (queuedPackets.isNotEmpty()) batch.add(queuedPackets.removeFirst())
        writeHttpResponse(sock, 200, "OK", EioCodec.encodePayload(batch))
    }

    private fun handleSioPacket(pkt: SioPacket) {
        when (pkt.type) {
            SioPacketType.CONNECT -> {
                val enc = SioParser.encodeConnect(pkt.namespace, mapOf("sid" to "poll-srv-${pkt.namespace}"))
                enqueueOutbound(EioPacket.message(enc.textFrame))
            }
            SioPacketType.DISCONNECT -> {
                disconnectedNamespaces.add(pkt.namespace)
            }
            SioPacketType.EVENT, SioPacketType.BINARY_EVENT -> {
                val ev = pkt.eventName() ?: return
                val args = pkt.eventArgs()
                when (ev) {
                    "echo" -> {
                        val ackId = pkt.id
                        if (ackId != null) {
                            val ack = SioParser.encodeAck(ackId, args, pkt.namespace)
                            enqueueOutbound(EioPacket.message(ack.textFrame))
                            for (b in ack.binaryAttachments) enqueueOutbound(EioPacket.binaryMessage(b))
                        } else {
                            val reply = SioParser.encodeEvent("echo_reply", args, pkt.namespace)
                            enqueueOutbound(EioPacket.message(reply.textFrame))
                            for (b in reply.binaryAttachments) enqueueOutbound(EioPacket.binaryMessage(b))
                        }
                    }
                    "stall_ack" -> {
                        // Intentionally omit ACK to test client timeout
                    }
                }
            }
            else -> Unit
        }
    }

    private fun handleHttp(method: String, bodyStr: String, sock: KNodeNetSocket) {
        if (method.equals("GET", ignoreCase = true)) {
            val forced = failGetStatus
            if (forced != null && openSent) {
                writeHttpResponse(sock, forced, "Error", "forced get failure")
                return
            }
            if (sendCorruptGetBody && openSent) {
                writeHttpResponse(sock, 200, "OK", "9corrupt-packet")
                return
            }
            if (!openSent) {
                openSent = true
                val openJson = OpenPayload(
                    sid = "poll-sid-1",
                    upgrades = if (allowUpgrade) listOf("websocket") else emptyList(),
                    pingInterval = 20_000L,
                    pingTimeout = 20_000L,
                    maxPayload = 1_000_000L
                ).toJson()
                writeHttpResponse(sock, 200, "OK", EioCodec.encodePacketToString(EioPacket.text(EioPacketType.OPEN, openJson)))
                return
            }
            if (wsProbed) {
                writeHttpResponse(sock, 200, "OK", EioCodec.encodePacketToString(EioPacket.simple(EioPacketType.NOOP)))
                return
            }
            if (queuedPackets.isNotEmpty()) {
                flushPoll(sock)
                return
            }
            val prev = pendingPollSock
            if (prev != null) {
                pendingPollSock = null
                writeHttpResponse(prev, 200, "OK", EioCodec.encodePacketToString(EioPacket.simple(EioPacketType.NOOP)))
            }
            pendingPollSock = sock
            return
        }

        if (method.equals("POST", ignoreCase = true)) {
            val forced = failPostStatus
            if (forced != null) {
                writeHttpResponse(sock, forced, "Error", "forced post error")
                return
            }
            val packets = EioCodec.decodePayload(bodyStr)
            observedPostPacketCounts.add(packets.size)
            for (p in packets) {
                sioDecoder.addEnginePacket(p)?.let(::handleSioPacket)
            }
            writeHttpResponse(sock, 200, "OK", "ok")
            return
        }

        writeHttpResponse(sock, 405, "Method Not Allowed", "")
    }
}

@JestSuite
val socketIoPollingLoopbackSuite: JestSuiteNode = jestSuite("SocketIoPollingLoopbackSuite") {
    describe("EngineIoPollingTransport HTTP/HTTPS, upgrade, and SocketIoClientSocket APIs") {
        it("exercises HTTP long-polling open/GET/POST batching, binary b<base64>, ack timeout, volatile, and namespaces") {
            val loop = KNodeEventLoop.current()
            val srv = MiniHttpAndWsEngineServer(allowUpgrade = false)
            val port = srv.start()
            try {
                val client = SocketIoClient(
                    url = "http://127.0.0.1:$port",
                    options = SocketIoClientOptions(
                        transports = listOf("polling"),
                        upgrade = false,
                        reconnection = false,
                        query = mapOf("auth" to "1"),
                        extraHeaders = mapOf("X-Test" to "polling"),
                        forceNew = true,
                        loop = loop
                    )
                )
                val chatSock = client.socket("/chat")
                val chatConnected = CompletableDeferred<Unit>()
                val chatEchoDef = CompletableDeferred<String>()
                chatSock.onConnect { if (!chatConnected.isCompleted) chatConnected.complete(Unit) }
                chatSock.on("echo_reply") { args ->
                    if (!chatEchoDef.isCompleted) chatEchoDef.complete(args.firstOrNull().toString())
                }

                client.connectAwait()
                chatSock.connect()
                withTimeout(5_000L) { chatConnected.await() }
                expect(client.activeTransportName).toBe("polling")

                // Binary + text batch over HTTP polling
                val ack = client.emitWithAckAwait("echo", mapOf("blob" to byteArrayOf(7, 8, 9)))
                @Suppress("UNCHECKED_CAST")
                val map = ack[0] as Map<String, Any?>
                expect((map["blob"] as KNodeBuffer).toByteArray().contentEquals(byteArrayOf(7, 8, 9))).toBe(true)

                // Connected volatile emit + volatile ack
                expect(client.volatile().emit("echo", "vol-msg")).toBe(true)
                val volAck = client.volatile().emitWithAckPromise("echo", "vol-ack").await()
                expect(volAck).toEqual(listOf("vol-ack"))

                // Ack timeout branch in SocketIoClientSocket
                var ackTimedOut = false
                try {
                    client.timeout(40L).emitWithAckAwait("stall_ack", "x")
                } catch (err: SioException) {
                    ackTimedOut = err.code == "ERR_SOCKETIO_ACK_TIMEOUT"
                }
                expect(ackTimedOut).toBe(true)

                chatSock.emit("echo", "chat-hi")
                expect(withTimeout(5_000L) { chatEchoDef.await() }).toBe("chat-hi")

                val disconnDef = CompletableDeferred<String>()
                chatSock.onDisconnect { r -> if (!disconnDef.isCompleted) disconnDef.complete(r) }
                chatSock.disconnect()
                expect(withTimeout(5_000L) { disconnDef.await() }).toBe("io client disconnect")

                client.dispose()
                expect(srv.observedPostPacketCounts.isNotEmpty()).toBe(true)
            } finally {
                srv.stop()
            }
        }

        it("supports HTTPS long-polling with TLS options", timeoutMs = 15_000L) {
            val loop = KNodeEventLoop.current()
            val (certPem, keyPem) = generatePollingTestCert("localhost")
            val httpsSrv = MiniHttpAndWsEngineServer(
                tlsOptions = KNodeTlsOptions(cert = KNodeBuffer.from(certPem), key = KNodeBuffer.from(keyPem)),
                allowUpgrade = false
            )
            val httpsPort = httpsSrv.start()
            try {
                val tlsClient = SocketIoClient(
                    url = "https://127.0.0.1:$httpsPort",
                    options = SocketIoClientOptions(
                        transports = listOf("polling"),
                        upgrade = false,
                        reconnection = false,
                        tlsOptions = KNodeTlsConnectOptions(
                            ca = listOf(KNodeBuffer.from(certPem)),
                            servername = "localhost",
                            rejectUnauthorized = true
                        ),
                        forceNew = true,
                        loop = loop
                    )
                )
                tlsClient.connectAwait()
                val res = tlsClient.emitWithAckAwait("echo", "over-https-poll")
                expect(res).toEqual(listOf("over-https-poll"))
                tlsClient.dispose()
            } finally {
                httpsSrv.stop()
            }
        }

        it("upgrades seamlessly from HTTP polling to WebSocket", timeoutMs = 15_000L) {
            val loop = KNodeEventLoop.current()
            val upgradeSrv = MiniHttpAndWsEngineServer(allowUpgrade = true)
            val upgradePort = upgradeSrv.start()
            try {
                val client = SocketIoClient(
                    url = "http://127.0.0.1:$upgradePort",
                    options = SocketIoClientOptions(
                        transports = listOf("polling", "websocket"),
                        upgrade = true,
                        reconnection = false,
                        forceNew = true,
                        loop = loop
                    )
                )
                val upgradedDef = CompletableDeferred<String>()
                client.onUpgrade { name -> if (!upgradedDef.isCompleted) upgradedDef.complete(name) }
                client.connectAwait()
                expect(withTimeout(5_000L) { upgradedDef.await() }).toBe("websocket")
                expect(client.activeTransportName).toBe("websocket")
                expect(client.emitWithAckAwait("echo", "post-upgrade")).toEqual(listOf("post-upgrade"))
                client.dispose()
            } finally {
                upgradeSrv.stop()
            }
        }

        it("surfaces polling HTTP status errors, corrupt payloads, and connection failures cleanly", timeoutMs = 15_000L) {
            val loop = KNodeEventLoop.current()

            // 1. Poll GET HTTP 500
            val badGetSrv = MiniHttpAndWsEngineServer(allowUpgrade = false, failGetStatus = 500)
            val badGetPort = badGetSrv.start()
            try {
                val c = SocketIoClient(
                    "http://127.0.0.1:$badGetPort",
                    SocketIoClientOptions(transports = listOf("polling"), upgrade = false, reconnection = false, forceNew = true, loop = loop)
                )
                val errDef = CompletableDeferred<Throwable>()
                c.manager.on("error") { args ->
                    val err = args.firstOrNull() as? Throwable
                    if (err != null && !errDef.isCompleted) errDef.complete(err)
                }
                c.connect().then { Unit }.catchError { /* poll 500 error triggers manager error */ }
                val err = withTimeout(5_000L) { errDef.await() }
                expect(err.message).toContain("HTTP status 500")
                c.dispose()
            } finally {
                badGetSrv.stop()
            }

            // 2. Poll POST HTTP 502 (CONNECT packet sends first POST)
            val badPostSrv = MiniHttpAndWsEngineServer(allowUpgrade = false, failPostStatus = 502)
            val badPostPort = badPostSrv.start()
            try {
                val c = SocketIoClient(
                    "http://127.0.0.1:$badPostPort",
                    SocketIoClientOptions(transports = listOf("polling"), upgrade = false, reconnection = false, forceNew = true, loop = loop)
                )
                val errDef = CompletableDeferred<Throwable>()
                c.manager.on("error") { args ->
                    val err = args.firstOrNull() as? Throwable
                    if (err != null && !errDef.isCompleted) errDef.complete(err)
                }
                c.connect().then { Unit }.catchError { /* POST 502 triggers manager error */ }
                val err = withTimeout(5_000L) { errDef.await() }
                expect(err.message).toContain("HTTP status 502")
                c.dispose()
            } finally {
                badPostSrv.stop()
            }

            // 3. Corrupt poll GET payload
            val corruptSrv = MiniHttpAndWsEngineServer(allowUpgrade = false, sendCorruptGetBody = true)
            val corruptPort = corruptSrv.start()
            try {
                val c = SocketIoClient(
                    "http://127.0.0.1:$corruptPort",
                    SocketIoClientOptions(transports = listOf("polling"), upgrade = false, reconnection = false, forceNew = true, loop = loop)
                )
                val errDef = CompletableDeferred<Throwable>()
                c.manager.on("error") { args ->
                    val err = args.firstOrNull() as? Throwable
                    if (err != null && !errDef.isCompleted) errDef.complete(err)
                }
                c.connect().then { Unit }.catchError { /* corrupt payload triggers manager error */ }
                withTimeout(5_000L) { errDef.await() }
                c.dispose()
            } finally {
                corruptSrv.stop()
            }

            // 4. Connection refused on polling + SocketIoClientSocket listener helpers (once, off, onAny, emit)
            val closedSrv = KNodeNet.createServer { it.destroy() }
            val closedBound = CompletableDeferred<Int>()
            closedSrv.onListening { closedBound.complete(closedSrv.address()?.port ?: 0) }
            closedSrv.listen(KNodeNetListenOptions(port = 0, host = "127.0.0.1"))
            val closedPort = withTimeout(5_000L) { closedBound.await() }
            closedSrv.close().await()
            val refusedClient = SocketIoClient(
                "http://127.0.0.1:$closedPort",
                SocketIoClientOptions(transports = listOf("polling"), upgrade = false, reconnection = false, forceNew = true, loop = loop)
            )
            val connErrDef = CompletableDeferred<Throwable>()
            refusedClient.onConnectError { err -> if (!connErrDef.isCompleted) connErrDef.complete(err) }
            refusedClient.connect().then { Unit }.catchError {}
            withTimeout(5_000L) { connErrDef.await() }
            refusedClient.dispose()

            // Verify once/off/onAny/emit on normal polling server
            val okSrv = MiniHttpAndWsEngineServer(allowUpgrade = false)
            val okPort = okSrv.start()
            try {
                val c = SocketIoClient(
                    "http://127.0.0.1:$okPort",
                    SocketIoClientOptions(transports = listOf("polling"), upgrade = false, reconnection = false, forceNew = true, loop = loop)
                )
                var onceCount = 0
                var removableCount = 0
                val anyEvents = ArrayList<String>()
                val removableDisp = c.defaultSocket.on("echo") { removableCount++ }
                c.defaultSocket.once("echo") { onceCount++ }
                c.defaultSocket.onAny { ev, _ -> anyEvents.add(ev) }
                c.connectAwait()
                expect(c.emitWithAckAwait("echo", "1")).toEqual(listOf("1"))
                removableDisp.dispose()
                c.defaultSocket.off("echo")
                expect(c.emitWithAckAwait("echo", "2")).toEqual(listOf("2"))
                expect(c.defaultSocket.emitWithAckPromise("echo", "3").await()).toEqual(listOf("3"))
                c.defaultSocket.emit("message", "message-payload")
                expect(onceCount <= 1).toBe(true)
                expect(removableCount).toBe(0) // emitWithAckAwait handles ack rather than listener event
                c.dispose()
            } finally {
                okSrv.stop()
            }
        }
    }
}
