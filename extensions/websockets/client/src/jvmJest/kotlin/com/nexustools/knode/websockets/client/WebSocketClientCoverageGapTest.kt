package com.nexustools.knode.websockets.client

import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.modules.net.KNodeNet
import com.nexustools.knode.websockets.common.WsDecodedEvent
import com.nexustools.knode.websockets.common.WsDeflateConfig
import com.nexustools.knode.websockets.common.WsFrame
import com.nexustools.knode.websockets.common.WsFrameEncoder
import com.nexustools.knode.websockets.common.WsFrameParser
import com.nexustools.knode.websockets.common.WsHandshakeValidator
import com.nexustools.knode.websockets.common.WsMessageAssembler
import com.nexustools.knode.websockets.common.WsOpcode
import com.nexustools.knode.websockets.common.WsPerMessageDeflate
import com.nexustools.knode.websockets.common.WsReadyState
import com.nexustools.knode.websockets.common.WsException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout

@JestSuite("WebSocketClientCoverageGap")
val webSocketClientCoverageGapSuite: JestSuiteNode = jestSuite("WebSocketClientCoverageGapTest") {

    it("covers WebSocketMessage models and WebSocketClientOptions argument validation") {
        val mText = WebSocketMessage.text("hello")
        val mBinArr = WebSocketMessage.binary(byteArrayOf(1, 2, 3))
        val mBinBuf = WebSocketMessage.binary(KNodeBuffer.from(byteArrayOf(4, 5)))
        expect(mText.asText()).toBe("hello")
        expect(mBinArr.asByteArray().toList()).toEqual(listOf<Byte>(1, 2, 3))
        expect(mBinBuf.asByteArray().toList()).toEqual(listOf<Byte>(4, 5))

        for (badFactory in listOf<() -> WebSocketClientOptions>(
            { WebSocketClientOptions(maxPayloadBytes = 0L) },
            { WebSocketClientOptions(fragmentThresholdBytes = -1) },
            { WebSocketClientOptions(handshakeTimeoutMs = -1L) },
            { WebSocketClientOptions(closeTimeoutMs = -1L) },
            { WebSocketClientOptions(highWaterMarkBytes = 0) }
        )) {
            var threw = false
            try {
                badFactory()
            } catch (err: IllegalArgumentException) {
                threw = err.message != null
            }
            expect(threw).toBe(true)
        }
    }

    it("covers fragmented frames, noContextTakeover deflate, send(ByteArray)/Buffer, pong, and terminate()", timeoutMs = 15_000L) {
        val loop = KNodeEventLoop.current()
        val deflateCfg = WsDeflateConfig(
            enabled = true,
            serverNoContextTakeover = true,
            clientNoContextTakeover = true,
            thresholdBytes = 32
        )
        val activeSockets = mutableListOf<KNodeNetSocket>()
        val srv = KNodeNet.createServer { sock ->
            activeSockets.add(sock)
            val handshakeBuf = StringBuilder()
            var upgraded = false
            val serverDeflate = WsPerMessageDeflate(deflateCfg, isServer = true)
            val parser = WsFrameParser(expectMasked = true, allowRsv1 = true)
            val assembler = WsMessageAssembler(deflate = serverDeflate)
            sock.onData { chunk ->
                val bytes = chunk.toByteArray()
                if (!upgraded) {
                    handshakeBuf.append(bytes.decodeToString())
                    val text = handshakeBuf.toString()
                    val hdrEnd = text.indexOf("\r\n\r\n")
                    if (hdrEnd >= 0) {
                        upgraded = true
                        val headersText = text.substring(0, hdrEnd)
                        var wsKey = ""
                        for (line in headersText.split("\r\n")) {
                            if (line.startsWith("sec-websocket-key:", ignoreCase = true)) {
                                wsKey = line.substringAfter(':').trim()
                            }
                        }
                        val accept = WsHandshakeValidator.computeAcceptKey(wsKey)
                        val resp = buildString {
                            append("HTTP/1.1 101 Switching Protocols\r\n")
                            append("Upgrade: websocket\r\n")
                            append("Connection: Upgrade\r\n")
                            append("Sec-WebSocket-Accept: $accept\r\n")
                            append("Sec-WebSocket-Protocol: chat\r\n")
                            append("Sec-WebSocket-Extensions: permessage-deflate; server_no_context_takeover; client_no_context_takeover\r\n\r\n")
                        }
                        sock.write(KNodeBuffer.from(resp, KNodeBufferEncoding.UTF8))
                    }
                } else {
                    for (ev in assembler.feed(parser.feed(bytes))) {
                        when (ev) {
                            is WsDecodedEvent.Text -> {
                                val raw = ev.text.encodeToByteArray()
                                val compressed = serverDeflate.shouldCompress(raw.size)
                                val outPayload = if (compressed) serverDeflate.compress(raw) else raw
                                sock.write(
                                    KNodeBuffer.wrap(
                                        WsFrameEncoder.encode(
                                            WsFrame(fin = true, rsv1 = compressed, opcode = WsOpcode.TEXT, masked = false, payload = outPayload)
                                        )
                                    )
                                )
                            }
                            is WsDecodedEvent.Binary -> {
                                val compressed = serverDeflate.shouldCompress(ev.bytes.size)
                                val outPayload = if (compressed) serverDeflate.compress(ev.bytes) else ev.bytes
                                sock.write(
                                    KNodeBuffer.wrap(
                                        WsFrameEncoder.encode(
                                            WsFrame(fin = true, rsv1 = compressed, opcode = WsOpcode.BINARY, masked = false, payload = outPayload)
                                        )
                                    )
                                )
                            }
                            is WsDecodedEvent.Ping -> {
                                sock.write(KNodeBuffer.wrap(WsFrameEncoder.encodePong(ev.payload, masked = false)))
                            }
                            is WsDecodedEvent.Pong, is WsDecodedEvent.Close -> {}
                        }
                    }
                }
            }
            sock.onClose { serverDeflate.close() }
        }
        val listening = CompletableDeferred<Int>()
        srv.onListening {
            val bound = srv.address()?.port ?: 0
            if (bound > 0 && !listening.isCompleted) listening.complete(bound)
        }
        srv.listen(KNodeNetListenOptions(port = 0, host = "127.0.0.1"), null)
        val port = withTimeout(5_000L) { listening.await() }
        val client = WebSocketClient(
            WebSocketClientOptions(
                url = "ws://127.0.0.1:$port/",
                protocols = listOf("chat"),
                perMessageDeflate = deflateCfg,
                fragmentThresholdBytes = 64,
                loop = loop
            )
        )
        try {
            client.connectAwait()
            expect(client.readyState).toBe(WsReadyState.OPEN)
            expect(client.protocol).toBe("chat")
            expect(client.extensions).toContain("permessage-deflate")
            expect(client.bufferedAmount >= 0L).toBe(true)

            val longText = "fragment-deflate-".repeat(20)
            val gotText = CompletableDeferred<String>()
            val gotBin = CompletableDeferred<ByteArray>()
            val gotPong = CompletableDeferred<ByteArray>()
            val closed = CompletableDeferred<Unit>()
            client.onText { if (!gotText.isCompleted) gotText.complete(it) }
            client.onBinary { if (!gotBin.isCompleted) gotBin.complete(it) }
            client.onPong { buf -> if (!gotPong.isCompleted) gotPong.complete(buf.toByteArray()) }
            client.onClose { _, _, _ -> if (!closed.isCompleted) closed.complete(Unit) }

            client.sendAwait(longText)
            expect(withTimeout(5_000L) { gotText.await() }).toBe(longText)

            val binPayload = ByteArray(150) { (it and 0xFF).toByte() }
            client.sendAwait(binPayload)
            expect(withTimeout(5_000L) { gotBin.await() }.toList()).toEqual(binPayload.toList())

            client.pong("unsolicited-pong".encodeToByteArray())
            client.ping("client-ping".encodeToByteArray())
            expect(withTimeout(5_000L) { gotPong.await() }.decodeToString()).toBe("client-ping")

            client.send(KNodeBuffer.from("buf-text", KNodeBufferEncoding.UTF8), isBinary = false)
            client.terminate()
            withTimeout(5_000L) { closed.await() }
            expect(client.readyState).toBe(WsReadyState.CLOSED)
        } finally {
            client.terminate()
            for (s in activeSockets) {
                s.destroy()
            }
            srv.close().await()
        }
    }

    it("covers WebSocketSocketTransport invalid URLs, 302 redirects, invalid redirect URL, handshake timeout, and drain callback", timeoutMs = 15_000L) {
        val loop = KNodeEventLoop.current()
        // 1. Invalid URL & unsupported scheme fail cleanly
        val badUrlClient = WebSocketClient(WebSocketClientOptions(url = "not-a-valid-ws-url", loop = loop))
        expect.suspending { badUrlClient.connectAwait() }.rejects.toThrow(WsException::class)
        val badSchemeClient = WebSocketClient(WebSocketClientOptions(url = "ftp://127.0.0.1:1/ws", loop = loop))
        expect.suspending { badSchemeClient.connectAwait() }.rejects.toThrow(WsException::class)

        // 2. Redirect & handshake timeout raw TCP server
        val sockets = mutableListOf<KNodeNetSocket>()
        val srv = KNodeNet.createServer { sock ->
            sockets.add(sock)
            val reqBuf = StringBuilder()
            var handled = false
            sock.onData { chunk ->
                val raw = chunk.toByteArray()
                if (!handled) {
                    reqBuf.append(raw.decodeToString())
                    val head = reqBuf.toString()
                    val end = head.indexOf("\r\n\r\n")
                    if (end >= 0) {
                        handled = true
                        val firstLine = head.lineSequence().firstOrNull().orEmpty()
                        var wsKey = ""
                        for (line in head.split("\r\n")) {
                            if (line.startsWith("sec-websocket-key:", ignoreCase = true)) {
                                wsKey = line.substringAfter(':').trim()
                            }
                        }
                        when {
                            firstLine.contains("/start") -> {
                                sock.write(KNodeBuffer.from("HTTP/1.1 302 Found\r\nLocation: /target\r\nContent-Length: 0\r\n\r\n", KNodeBufferEncoding.UTF8))
                                sock.end()
                            }
                            firstLine.contains("/bad-redir") -> {
                                sock.write(KNodeBuffer.from("HTTP/1.1 302 Found\r\nLocation: http://[::bad\r\nContent-Length: 0\r\n\r\n", KNodeBufferEncoding.UTF8))
                                sock.end()
                            }
                            firstLine.contains("/silent") -> Unit
                            else -> {
                                val accept = WsHandshakeValidator.computeAcceptKey(wsKey)
                                sock.write(
                                    KNodeBuffer.from(
                                        "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n",
                                        KNodeBufferEncoding.UTF8
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }
        val boundDef = CompletableDeferred<Int>()
        srv.onListening {
            val p = srv.address()?.port ?: 0
            if (p > 0 && !boundDef.isCompleted) boundDef.complete(p)
        }
        srv.listen(KNodeNetListenOptions(port = 0, host = "127.0.0.1"), null)
        val port = withTimeout(5_000L) { boundDef.await() }
        try {
            val redirClient = WebSocketClient(
                WebSocketClientOptions(
                    url = "ws://127.0.0.1:$port/start",
                    origin = "https://client.local",
                    highWaterMarkBytes = 4,
                    followRedirects = true,
                    loop = loop
                )
            )
            val drained = CompletableDeferred<Unit>()
            redirClient.onDrain { if (!drained.isCompleted) drained.complete(Unit) }
            redirClient.connectAwait()
            expect(redirClient.handshakeStatusCode).toBe(101)
            expect(redirClient.responseHeaders["upgrade"]?.lowercase()).toBe("websocket")
            redirClient.sendAwait("drain-trigger")
            withTimeout(5_000L) { drained.await() }
            redirClient.terminate()

            val badRedirClient = WebSocketClient(WebSocketClientOptions(url = "ws://127.0.0.1:$port/bad-redir", loop = loop))
            expect.suspending { badRedirClient.connectAwait() }.rejects.toThrow(WsException::class)
            badRedirClient.terminate()

            val timeoutClient = WebSocketClient(
                WebSocketClientOptions(url = "ws://127.0.0.1:$port/silent", handshakeTimeoutMs = 40L, loop = loop)
            )
            expect.suspending { timeoutClient.connectAwait() }.rejects.toThrow(WsException::class)
            timeoutClient.terminate()
        } finally {
            for (s in sockets) s.destroy()
            srv.close().await()
        }
    }
}
