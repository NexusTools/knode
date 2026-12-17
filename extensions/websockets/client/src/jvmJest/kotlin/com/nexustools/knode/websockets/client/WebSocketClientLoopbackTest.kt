package com.nexustools.knode.websockets.client

import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeException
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
import com.nexustools.knode.websockets.common.WsCloseCode
import com.nexustools.knode.websockets.common.WsDecodedEvent
import com.nexustools.knode.websockets.common.WsDeflateConfig
import com.nexustools.knode.websockets.common.WsException
import com.nexustools.knode.websockets.common.WsFrame
import com.nexustools.knode.websockets.common.WsFrameEncoder
import com.nexustools.knode.websockets.common.WsFrameParser
import com.nexustools.knode.websockets.common.WsHandshakeValidator
import com.nexustools.knode.websockets.common.WsMessageAssembler
import com.nexustools.knode.websockets.common.WsOpcode
import com.nexustools.knode.websockets.common.WsPerMessageDeflate
import com.nexustools.knode.websockets.common.WsReadyState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout

private suspend fun generateWsTestCert(commonName: String = "localhost"): Pair<String, String> {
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
    val serial = tlv(0x02, byteArrayOf(0x01, 0x66, 0x77, 0x88.toByte()))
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

private fun endSocketGracefully(sock: KNodeNetSocket) {
    sock.end().catchError { err ->
        if ((err as? KNodeException)?.code != "ERR_STREAM_DESTROYED") {
            throw err
        }
    }
}

private class MiniWsLoopbackServer(
    private val tlsOptions: KNodeTlsOptions? = null,
    var supportedProtocols: List<String> = listOf("json", "chat"),
    var deflateConfig: WsDeflateConfig = WsDeflateConfig(enabled = true, thresholdBytes = 16),
    var onCustomHttpHead: ((method: String, path: String, headers: Map<String, String>, sock: KNodeNetSocket) -> Boolean)? = null,
    var sendMaskedServerFrame: Boolean = false,
    var ignorePings: Boolean = false,
    var dropAfterHandshake: Boolean = false
) {
    private var server: KNodeNetServer? = null
    private val activeSockets = mutableListOf<KNodeNetSocket>()
    val receivedHeaders = mutableListOf<Map<String, String>>()
    val receivedPaths = mutableListOf<String>()

    suspend fun start(): Int {
        val listening = CompletableDeferred<Int>()
        val srv = if (tlsOptions != null) {
            KNodeTls.createServer(tlsOptions) { sock -> handleClient(sock) }
        } else {
            KNodeNet.createServer { sock -> handleClient(sock) }
        }
        server = srv
        srv.onListening { listening.complete(srv.address()?.port ?: 0) }
        srv.onError { err -> if (!listening.isCompleted) listening.completeExceptionally(err) }
        srv.listen(KNodeNetListenOptions(port = 0, host = "127.0.0.1"))
        return withTimeout(5_000L) { listening.await() }
    }

    suspend fun stop() {
        for (s in activeSockets.toList()) {
            s.destroy()
        }
        activeSockets.clear()
        server?.close()?.await()
        server = null
    }

    private fun handleClient(sock: KNodeNetSocket) {
        activeSockets.add(sock)
        var headerBuf = ByteArray(0)
        var upgraded = false
        var parser: WsFrameParser? = null
        var assembler: WsMessageAssembler? = null
        var deflate: WsPerMessageDeflate? = null

        sock.onError {
            sock.destroy()
        }

        sock.onData { chunk ->
            val bytes = chunk.toByteArray()
            if (!upgraded) {
                headerBuf += bytes
                val headStr = headerBuf.decodeToString()
                val idx = headStr.indexOf("\r\n\r\n")
                if (idx < 0) return@onData
                val lines = headStr.substring(0, idx).split("\r\n")
                val reqParts = lines[0].split(' ')
                val method = reqParts[0]
                val path = reqParts[1]
                val headers = linkedMapOf<String, String>()
                for (i in 1 until lines.size) {
                    val colon = lines[i].indexOf(':')
                    if (colon > 0) {
                        headers[lines[i].substring(0, colon).trim().lowercase()] = lines[i].substring(colon + 1).trim()
                    }
                }
                receivedPaths.add(path)
                receivedHeaders.add(headers)
                if (onCustomHttpHead?.invoke(method, path, headers, sock) == true) {
                    return@onData
                }
                val hs = WsHandshakeValidator.validateClientRequest(
                    method = method,
                    headers = headers,
                    supportedProtocols = supportedProtocols,
                    deflateConfig = deflateConfig
                )
                val resp = buildString {
                    append("HTTP/1.1 101 Switching Protocols\r\n")
                    for ((k, v) in hs.responseHeaders) append(k).append(": ").append(v).append("\r\n")
                    append("X-Server-Tag: mini-ws\r\n\r\n")
                }
                sock.write(KNodeBuffer.from(resp))
                upgraded = true
                if (dropAfterHandshake) {
                    sock.destroy()
                    return@onData
                }
                deflate = hs.deflateConfig?.takeIf { it.enabled }?.let { WsPerMessageDeflate(it, isServer = true) }
                parser = WsFrameParser(expectMasked = true, allowRsv1 = deflate != null)
                assembler = WsMessageAssembler(deflate = deflate, validateUtf8 = true)
                val remainder = headerBuf.copyOfRange(idx + 4, headerBuf.size)
                if (remainder.isNotEmpty()) {
                    processFrames(sock, remainder, parser!!, assembler!!, deflate)
                }
            } else {
                processFrames(sock, bytes, parser!!, assembler!!, deflate)
            }
        }
        sock.onClose {
            deflate?.close()
        }
    }

    private fun processFrames(
        sock: KNodeNetSocket,
        bytes: ByteArray,
        parser: WsFrameParser,
        assembler: WsMessageAssembler,
        deflate: WsPerMessageDeflate?
    ) {
        val events = assembler.feed(parser.feed(bytes))
        for (ev in events) {
            when (ev) {
                is WsDecodedEvent.Text -> {
                    val replyBytes = ("echo:" + ev.text).encodeToByteArray()
                    val useDeflate = deflate != null && deflate.shouldCompress(replyBytes.size)
                    val payload = if (useDeflate) deflate!!.compress(replyBytes) else replyBytes
                    val wire = WsFrameEncoder.encode(
                        WsFrame(fin = true, rsv1 = useDeflate, opcode = WsOpcode.TEXT, masked = sendMaskedServerFrame, payload = payload)
                    )
                    sock.write(KNodeBuffer.wrap(wire))
                }
                is WsDecodedEvent.Binary -> {
                    sock.write(KNodeBuffer.wrap(WsFrameEncoder.encodeBinary(ev.bytes.reversedArray(), masked = false)))
                }
                is WsDecodedEvent.Ping -> {
                    if (!ignorePings) {
                        sock.write(KNodeBuffer.wrap(WsFrameEncoder.encodePong(ev.payload, masked = false)))
                    }
                }
                is WsDecodedEvent.Pong -> Unit
                is WsDecodedEvent.Close -> {
                    sock.write(KNodeBuffer.wrap(WsFrameEncoder.encodeClose(ev.code, ev.reason, masked = false)))
                    sock.flush().finallyDo { sock.destroy() }
                }
            }
        }
    }
}

@JestSuite
val webSocketClientLoopbackSuite: JestSuiteNode = jestSuite("WebSocketClientLoopback") {
    describe("WebSocketClient + WebSocketSocketTransport loopback") {
        it("exchanges fragmented & deflated text/binary, ping/pong, headers/subprotocol, drain, and close handshake") {
            val loop = KNodeEventLoop.current()
            val srv = MiniWsLoopbackServer()
            val port = srv.start()
            try {
                val client = WebSocketClient(
                    WebSocketClientOptions(
                        url = "ws://127.0.0.1:$port/socket?v=2",
                        protocols = listOf("chat", "json"),
                        headers = mapOf("X-Token" to "abc-123"),
                        origin = "https://client.local",
                        perMessageDeflate = WsDeflateConfig(enabled = true, thresholdBytes = 16),
                        fragmentThresholdBytes = 8,
                        highWaterMarkBytes = 16,
                        loop = loop
                    )
                )

                val upgradedDef = CompletableDeferred<Pair<Int, Map<String, String>>>()
                val textEchoDef = CompletableDeferred<String>()
                val binEchoDef = CompletableDeferred<ByteArray>()
                val pongDef = CompletableDeferred<String>()
                val drainDef = CompletableDeferred<Unit>()
                val closeDef = CompletableDeferred<Triple<Int, String, Boolean>>()

                client.on("upgrade") { args ->
                    @Suppress("UNCHECKED_CAST")
                    upgradedDef.complete((args[0] as Int) to (args[1] as Map<String, String>))
                }
                client.onText { txt -> if (!textEchoDef.isCompleted) textEchoDef.complete(txt) }
                client.onBinary { bin -> if (!binEchoDef.isCompleted) binEchoDef.complete(bin) }
                client.onPong { buf -> if (!pongDef.isCompleted) pongDef.complete(buf.toString(KNodeBufferEncoding.UTF8)) }
                client.onDrain { if (!drainDef.isCompleted) drainDef.complete(Unit) }
                client.onClose { code, reason, clean ->
                    if (!closeDef.isCompleted) closeDef.complete(Triple(code, reason, clean))
                }

                client.connectAwait()
                expect(client.isOpen).toBe(true)
                expect(client.protocol).toBe("chat")
                expect(client.handshakeStatusCode).toBe(101)
                expect(client.responseHeaders["x-server-tag"]).toBe("mini-ws")
                expect(client.extensions).toContain("permessage-deflate")

                val (upCode, _) = withTimeout(5_000L) { upgradedDef.await() }
                expect(upCode).toBe(101)
                expect(srv.receivedPaths.last()).toBe("/socket?v=2")
                expect(srv.receivedHeaders.last()["x-token"]).toBe("abc-123")
                expect(srv.receivedHeaders.last()["origin"]).toBe("https://client.local")

                val bigMsg = "Repeated-message-for-deflate-and-fragmentation-test-0123456789"
                client.sendAwait(bigMsg)
                expect(withTimeout(5_000L) { textEchoDef.await() }).toBe("echo:$bigMsg")
                withTimeout(5_000L) { drainDef.await() }

                client.sendAwait(byteArrayOf(1, 2, 3, 4))
                expect(withTimeout(5_000L) { binEchoDef.await() }.contentEquals(byteArrayOf(4, 3, 2, 1))).toBe(true)

                client.ping(KNodeBuffer.from("hb")).await()
                expect(withTimeout(5_000L) { pongDef.await() }).toBe("hb")

                client.closeAwait(WsCloseCode.NORMAL_CLOSURE.code, "done")
                val closeInfo = withTimeout(5_000L) { closeDef.await() }
                expect(closeInfo.first).toBe(WsCloseCode.NORMAL_CLOSURE.code)
                expect(closeInfo.second).toBe("done")
                expect(closeInfo.third).toBe(true)
            } finally {
                srv.stop()
            }
        }

        it("supports wss:// TLS loopback and HTTP 302 redirect following", timeoutMs = 15_000L) {
            val loop = KNodeEventLoop.current()
            val (certPem, keyPem) = generateWsTestCert("localhost")
            val tlsSrv = MiniWsLoopbackServer(
                tlsOptions = KNodeTlsOptions(cert = KNodeBuffer.from(certPem), key = KNodeBuffer.from(keyPem))
            )
            val tlsPort = tlsSrv.start()

            val redirectSrv = MiniWsLoopbackServer(
                onCustomHttpHead = { _, _, _, sock ->
                    sock.write(KNodeBuffer.from("HTTP/1.1 302 Found\r\nLocation: wss://127.0.0.1:$tlsPort/final\r\nContent-Length: 0\r\n\r\n"))
                    sock.flush().finallyDo { sock.destroy() }
                    true
                }
            )
            val redirPort = redirectSrv.start()

            try {
                val client = WebSocketClient(
                    WebSocketClientOptions(
                        url = "ws://127.0.0.1:$redirPort/old",
                        followRedirects = true,
                        handshakeTimeoutMs = 3_000L,
                        tlsOptions = KNodeTlsConnectOptions(
                            ca = listOf(KNodeBuffer.from(certPem)),
                            servername = "localhost",
                            rejectUnauthorized = true
                        ),
                        loop = loop
                    )
                )
                val echoDef = CompletableDeferred<String>()
                client.onText { if (!echoDef.isCompleted) echoDef.complete(it) }
                client.onError { err -> if (!echoDef.isCompleted) echoDef.completeExceptionally(err) }
                client.connectAwait()
                client.sendAwait("over-wss-after-redirect")
                expect(withTimeout(5_000L) { echoDef.await() }).toBe("echo:over-wss-after-redirect")
                expect(tlsSrv.receivedPaths.last()).toBe("/final")
                client.closeAwait()
            } finally {
                redirectSrv.stop()
                tlsSrv.stop()
            }
        }

        it("handles handshake rejection, unexpected close, protocol violation, and pingTimeout", timeoutMs = 15_000L) {
            val loop = KNodeEventLoop.current()

            // 1. HTTP 403 rejection
            val rejectSrv = MiniWsLoopbackServer(
                onCustomHttpHead = { _, _, _, sock ->
                    sock.write(KNodeBuffer.from("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\n\r\n"))
                    endSocketGracefully(sock)
                    true
                }
            )
            val rejectPort = rejectSrv.start()
            try {
                val c = WebSocketClient("ws://127.0.0.1:$rejectPort/ws", options = WebSocketClientOptions(loop = loop))
                val errDef = CompletableDeferred<Throwable>()
                c.onError { if (!errDef.isCompleted) errDef.complete(it) }
                expect.suspending { c.connectAwait() }.rejects.toThrow(WsException::class)
                expect(withTimeout(2_000L) { errDef.await() }).toBeInstanceOf(WsException::class)
            } finally {
                rejectSrv.stop()
            }

            // 2. Masked server frame violation + pingTimeout
            val badFrameSrv = MiniWsLoopbackServer(sendMaskedServerFrame = true)
            val badPort = badFrameSrv.start()
            try {
                val c = WebSocketClient("ws://127.0.0.1:$badPort/ws", options = WebSocketClientOptions(loop = loop))
                val errDef = CompletableDeferred<Throwable>()
                val closeDef = CompletableDeferred<Triple<Int, String, Boolean>>()
                c.onError { if (!errDef.isCompleted) errDef.complete(it) }
                c.onClose { code, r, clean -> if (!closeDef.isCompleted) closeDef.complete(Triple(code, r, clean)) }
                c.connectAwait()
                c.sendAwait("trigger-masked-reply")
                expect(withTimeout(5_000L) { errDef.await() }.message).toContain("masked")
                val closed = withTimeout(5_000L) { closeDef.await() }
                expect(closed.third).toBe(false)
                expect(c.readyState).toBe(WsReadyState.CLOSED)
            } finally {
                badFrameSrv.stop()
            }

            // 3. Keepalive pingTimeout
            val silentPongSrv = MiniWsLoopbackServer(ignorePings = true)
            val silentPort = silentPongSrv.start()
            try {
                val c = WebSocketClient(
                    WebSocketClientOptions(
                        url = "ws://127.0.0.1:$silentPort/ws",
                        pingIntervalMs = 30L,
                        pingTimeoutMs = 40L,
                        loop = loop
                    )
                )
                val errDef = CompletableDeferred<Throwable>()
                val closeDef = CompletableDeferred<Unit>()
                c.onError { if (!errDef.isCompleted) errDef.complete(it) }
                c.onClose { _, _, _ -> if (!closeDef.isCompleted) closeDef.complete(Unit) }
                c.connectAwait()
                expect(withTimeout(5_000L) { errDef.await() }.message).toContain("ping timeout")
                withTimeout(5_000L) { closeDef.await() }
            } finally {
                silentPongSrv.stop()
            }
        }

        it("enforces maxRedirects, rejects missing Location or malformed HTTP response, handles closeTimeoutMs, and terminate()", timeoutMs = 15_000L) {
            val loop = KNodeEventLoop.current()

            // 1. Exceeding maxRedirects rejects with 302 handshake failure
            val loopSrv = MiniWsLoopbackServer(
                onCustomHttpHead = { _, path, _, sock ->
                    val next = if (path == "/loop1") "/loop2" else "/loop3"
                    sock.write(KNodeBuffer.from("HTTP/1.1 302 Found\r\nLocation: $next\r\nContent-Length: 0\r\n\r\n"))
                    endSocketGracefully(sock)
                    true
                }
            )
            val loopPort = loopSrv.start()
            try {
                val c = WebSocketClient(
                    WebSocketClientOptions(
                        url = "ws://127.0.0.1:$loopPort/loop1",
                        followRedirects = true,
                        maxRedirects = 1,
                        loop = loop
                    )
                )
                c.onError {}
                expect.suspending { c.connectAwait() }.rejects.toThrow("302")
            } finally {
                loopSrv.stop()
            }

            // 2. Missing Location on 302 & malformed status line
            val badHttpSrv = MiniWsLoopbackServer(
                onCustomHttpHead = { _, path, _, sock ->
                    if (path == "/no-loc") {
                        sock.write(KNodeBuffer.from("HTTP/1.1 302 Found\r\nContent-Length: 0\r\n\r\n"))
                    } else {
                        sock.write(KNodeBuffer.from("GARBAGE\r\n\r\n"))
                    }
                    endSocketGracefully(sock)
                    true
                }
            )
            val badHttpPort = badHttpSrv.start()
            try {
                val noLoc = WebSocketClient(WebSocketClientOptions(url = "ws://127.0.0.1:$badHttpPort/no-loc", followRedirects = true, loop = loop))
                noLoc.onError {}
                expect.suspending { noLoc.connectAwait() }.rejects.toThrow("302")

                val garbled = WebSocketClient("ws://127.0.0.1:$badHttpPort/garbled", options = WebSocketClientOptions(loop = loop))
                garbled.onError {}
                expect.suspending { garbled.connectAwait() }.rejects.toThrow(WsException::class)
            } finally {
                badHttpSrv.stop()
            }

            // 3. Close handshake timeout (peer ignores Close frame) + long close reason + send(KNodeBuffer) + terminate while OPEN
            val muteSockets = mutableListOf<KNodeNetSocket>()
            val muteCloseSrv = KNodeNet.createServer { sock ->
                muteSockets.add(sock)
                sock.onError {}
                sock.onEnd { sock.destroy() }
                var upgraded = false
                sock.onData { buf ->
                    if (!upgraded) {
                        val txt = buf.toString(KNodeBufferEncoding.UTF8)
                        val keyLine = txt.lineSequence().firstOrNull { it.lowercase().startsWith("sec-websocket-key:") }
                        val key = keyLine?.substringAfter(':')?.trim().orEmpty()
                        val accept = WsHandshakeValidator.computeAcceptKey(key)
                        sock.write(KNodeBuffer.from("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n"))
                        upgraded = true
                    }
                }
            }
            val muteBound = CompletableDeferred<Int>()
            muteCloseSrv.onListening { muteBound.complete(muteCloseSrv.address()?.port ?: 0) }
            muteCloseSrv.listen(KNodeNetListenOptions(host = "127.0.0.1", port = 0))
            val mutePort = withTimeout(5_000L) { muteBound.await() }
            try {
                val c = WebSocketClient(
                    WebSocketClientOptions(
                        url = "ws://127.0.0.1:$mutePort/ws",
                        closeTimeoutMs = 40L,
                        loop = loop
                    )
                )
                c.onError {}
                val closeDef = CompletableDeferred<Pair<Int, Boolean>>()
                c.onClose { code, _, clean -> if (!closeDef.isCompleted) closeDef.complete(code to clean) }
                c.connectAwait()
                c.sendAwait(KNodeBuffer.from("buf-text"), isBinary = false)
                c.pong().await()
                c.closeAwait(1000, "peer-mute")
                val res = withTimeout(5_000L) { closeDef.await() }
                expect(res.second).toBe(false)

                val c2 = WebSocketClient("ws://127.0.0.1:$mutePort/ws", options = WebSocketClientOptions(loop = loop))
                c2.onError {}
                val c2Close = CompletableDeferred<Boolean>()
                c2.onClose { _, _, clean -> if (!c2Close.isCompleted) c2Close.complete(clean) }
                c2.connectAwait()
                c2.terminate()
                expect(withTimeout(5_000L) { c2Close.await() }).toBe(false)
            } finally {
                muteSockets.forEach { it.destroy() }
                muteCloseSrv.close().await()
            }
        }
    }
}
