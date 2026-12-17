package com.nexustools.knode.websockets.server

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeHttpServerOptions
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.modules.crypto.KNodeCrypto
import com.nexustools.knode.modules.http.KNodeHttp
import com.nexustools.knode.modules.net.KNodeNet
import com.nexustools.knode.websockets.client.WebSocketClient
import com.nexustools.knode.websockets.client.WebSocketClientOptions
import com.nexustools.knode.websockets.common.WsException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout

private suspend fun generateGapWsCert(commonName: String = "localhost"): Pair<String, String> {
    val kp = KNodeCrypto.generateKeyPair("rsa", KNodeKeyPairOptions(modulusLength = 2048)).await()
    fun extractDer(pem: String): ByteArray {
        val b64 = pem.replace("\r\n", "\n").lineSequence().filter { !it.startsWith("-----") && it.isNotBlank() }.joinToString("")
        return KNodeBuffer.from(b64, KNodeBufferEncoding.BASE64).toByteArray()
    }
    fun tlv(tag: Int, content: ByteArray): ByteArray {
        val len = content.size
        val lb = when {
            len < 128 -> byteArrayOf(len.toByte())
            len < 256 -> byteArrayOf(0x81.toByte(), len.toByte())
            else -> byteArrayOf(0x82.toByte(), (len ushr 8).toByte(), len.toByte())
        }
        return ByteArray(1 + lb.size + len).apply {
            this[0] = tag.toByte(); lb.copyInto(this, 1); content.copyInto(this, 1 + lb.size)
        }
    }
    val spki = extractDer(kp.publicKeyPem)
    val alg = tlv(0x30, tlv(0x06, byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B)) + byteArrayOf(0x05, 0x00))
    val ver = tlv(0xA0, byteArrayOf(0x02, 0x01, 0x02))
    val ser = tlv(0x02, byteArrayOf(0x01, 0x22, 0x44, 0x66))
    val name = tlv(0x30, tlv(0x31, tlv(0x30, tlv(0x06, byteArrayOf(0x55, 0x04, 0x03)) + tlv(0x0C, commonName.encodeToByteArray()))))
    val valTime = tlv(0x30, tlv(0x17, "250101000000Z".encodeToByteArray()) + tlv(0x17, "350101000000Z".encodeToByteArray()))
    val san = tlv(0x30, tlv(0x06, byteArrayOf(0x55, 0x1D, 0x11)) + tlv(0x04, tlv(0x30, tlv(0x82, commonName.encodeToByteArray()) + tlv(0x87, byteArrayOf(127, 0, 0, 1)))))
    val bc = tlv(0x30, tlv(0x06, byteArrayOf(0x55, 0x1D, 0x13)) + tlv(0x01, byteArrayOf(0xFF.toByte())) + tlv(0x04, tlv(0x30, byteArrayOf(0x01, 0x01, 0xFF.toByte()))))
    val tbs = tlv(0x30, ver + ser + alg + name + valTime + name + spki + tlv(0xA3, tlv(0x30, bc + san)))
    val sig = KNodeCrypto.sign("sha256", KNodeBuffer.wrap(tbs), kp.privateKeyPem).toByteArray()
    val certDer = tlv(0x30, tbs + alg + tlv(0x03, byteArrayOf(0x00) + sig))
    val b64 = KNodeBuffer.wrap(certDer).toString(KNodeBufferEncoding.BASE64)
    val pem = buildString {
        append("-----BEGIN CERTIFICATE-----\n")
        for (i in b64.indices step 64) append(b64, i, minOf(i + 64, b64.length)).append('\n')
        append("-----END CERTIFICATE-----\n")
    }
    return pem to kp.privateKeyPem
}

@JestSuite("WebSocketServerCoverageGap")
val webSocketServerCoverageGapSuite: JestSuiteNode = jestSuite("WebSocketServerCoverageGapTest") {

    it("covers WebSocketServerOptions validation, standalone HTTP 426 response, wrong-path 404, verifyClient 401, wss:// TLS, and broadcast", timeoutMs = 20_000L) {
        for (badFactory in listOf<() -> WebSocketServerOptions>(
            { WebSocketServerOptions(port = -1) },
            { WebSocketServerOptions(maxPayloadBytes = 0L) },
            { WebSocketServerOptions(fragmentThresholdBytes = -1) }
        )) {
            var threw = false
            try {
                badFactory()
            } catch (err: IllegalArgumentException) {
                threw = err.message != null
            }
            expect(threw).toBe(true)
        }

        val loop = KNodeEventLoop.current()
        val (certPem, keyPem) = generateGapWsCert("localhost")
        val tlsSrv = WebSocketServer(
            WebSocketServerOptions(
                host = "127.0.0.1",
                port = 0,
                path = "/wss",
                tlsOptions = KNodeTlsOptions(cert = KNodeBuffer.from(certPem), key = KNodeBuffer.from(keyPem)),
                verifyClient = { req -> req.headers["x-allow"] != "no" },
                loop = loop
            )
        )
        val serverConn = CompletableDeferred<WebSocketConnection>()
        tlsSrv.onConnection { conn, _ ->
            if (!serverConn.isCompleted) serverConn.complete(conn)
        }
        val port = tlsSrv.listenAwait()
        expect(tlsSrv.listening).toBe(true)
        expect(tlsSrv.httpServer != null).toBe(true)

        val tlsClientOpts = KNodeTlsConnectOptions(
            ca = listOf(KNodeBuffer.from(certPem)),
            servername = "localhost",
            rejectUnauthorized = true
        )
        try {
            // Wrong path rejects with 404
            val wrongPath = WebSocketClient(
                WebSocketClientOptions(url = "wss://127.0.0.1:$port/other", tlsOptions = tlsClientOpts, loop = loop)
            )
            wrongPath.onError {}
            expect.suspending { wrongPath.connectAwait() }.rejects.toThrow(WsException::class)

            // verifyClient returns false -> rejects
            val rejected = WebSocketClient(
                WebSocketClientOptions(
                    url = "wss://127.0.0.1:$port/wss",
                    headers = mapOf("x-allow" to "no"),
                    tlsOptions = tlsClientOpts,
                    loop = loop
                )
            )
            rejected.onError {}
            expect.suspending { rejected.connectAwait() }.rejects.toThrow(WsException::class)

            // Valid wss:// connection + broadcast binary/text + WebSocketConnection properties
            val okClient = WebSocketClient(
                WebSocketClientOptions(url = "wss://127.0.0.1:$port/wss", tlsOptions = tlsClientOpts, loop = loop)
            )
            val gotTxt = CompletableDeferred<String>()
            val gotBin = CompletableDeferred<ByteArray>()
            okClient.onText { if (!gotTxt.isCompleted) gotTxt.complete(it) }
            okClient.onBinary { if (!gotBin.isCompleted) gotBin.complete(it) }
            okClient.connectAwait()

            val conn = withTimeout(5_000L) { serverConn.await() }
            expect(conn.remotePort != null).toBe(true)
            expect(conn.bufferedAmount >= 0L).toBe(true)
            expect(tlsSrv.clients.size).toBe(1)

            tlsSrv.broadcast(byteArrayOf(7, 8, 9))
            expect(withTimeout(5_000L) { gotBin.await() }.toList()).toEqual(listOf<Byte>(7, 8, 9))

            conn.send(KNodeBuffer.from("srv-buf-text", KNodeBufferEncoding.UTF8), isBinary = false)
            expect(withTimeout(5_000L) { gotTxt.await() }).toBe("srv-buf-text")

            conn.pong(byteArrayOf(1))
            okClient.closeAwait()
        } finally {
            tlsSrv.closeAwait()
        }

        // Plain HTTP non-upgrade request to standalone WebSocketServer -> 426 Upgrade Required
        val plainSrv = WebSocketServer(WebSocketServerOptions(host = "127.0.0.1", port = 0, loop = loop))
        val plainPort = plainSrv.listenAwait()
        try {
            val statusDef = CompletableDeferred<Int>()
            val req = KNodeHttp.request("http://127.0.0.1:$plainPort/") { res ->
                statusDef.complete(res.statusCode ?: 0)
            }
            req.end()
            expect(withTimeout(5_000L) { statusDef.await() }).toBe(426)
        } finally {
            plainSrv.closeAwait()
        }
    }

    it("covers WsHttpServer 431 header overflow, 400 unhandled upgrade, PrefixedNetSocket forwarding, and WebSocketConnection closed-state guards", timeoutMs = 15_000L) {
        val loop = KNodeEventLoop.current()
        val rawTcp = KNodeNet.createServer()
        var receivedPostBody = ""
        val wsHttp = WsHttpServer(
            transportServer = rawTcp,
            httpOptions = KNodeHttpServerOptions(maxHeaderSize = 160)
        ) { req, res ->
            val chunks = mutableListOf<Byte>()
            req.onData { buf -> chunks.addAll(buf.toByteArray().toList()) }
            req.onEnd {
                receivedPostBody = chunks.toByteArray().decodeToString()
                res.statusCode = 200
                res.end(KNodeBuffer.from("echo:$receivedPostBody", KNodeBufferEncoding.UTF8))
            }
        }
        val listenDone = CompletableDeferred<Int>()
        wsHttp.onListening {
            val p = wsHttp.address()?.port ?: 0
            if (p > 0 && !listenDone.isCompleted) listenDone.complete(p)
        }
        wsHttp.listen(KNodeNetListenOptions(port = 0, host = "127.0.0.1"), null)
        val port = withTimeout(5_000L) { listenDone.await() }
        try {
            // 1. Oversized headers -> 431
            val s1Connected = CompletableDeferred<Unit>()
            val s1Out = StringBuilder()
            val s1Closed = CompletableDeferred<String>()
            val s1 = KNodeNet.connect(KNodeNetConnectOptions(port = port, host = "127.0.0.1")) {
                if (!s1Connected.isCompleted) s1Connected.complete(Unit)
            }
            s1.onData { b -> s1Out.append(b.toString(KNodeBufferEncoding.UTF8)) }
            s1.onEnd { if (!s1Closed.isCompleted) s1Closed.complete(s1Out.toString()) }
            withTimeout(5_000L) { s1Connected.await() }
            s1.write(KNodeBuffer.from("GET / HTTP/1.1\r\nX-Big: ${"A".repeat(180)}\r\n\r\n", KNodeBufferEncoding.UTF8))
            expect(withTimeout(5_000L) { s1Closed.await() }).toContain("431")
            s1.destroy()

            // 2. Upgrade header with no upgrade listener -> 400
            val s2Connected = CompletableDeferred<Unit>()
            val s2Out = StringBuilder()
            val s2Closed = CompletableDeferred<String>()
            val s2 = KNodeNet.connect(KNodeNetConnectOptions(port = port, host = "127.0.0.1")) {
                if (!s2Connected.isCompleted) s2Connected.complete(Unit)
            }
            s2.onData { b -> s2Out.append(b.toString(KNodeBufferEncoding.UTF8)) }
            s2.onEnd { if (!s2Closed.isCompleted) s2Closed.complete(s2Out.toString()) }
            withTimeout(5_000L) { s2Connected.await() }
            s2.write(KNodeBuffer.from("GET / HTTP/1.1\r\nHost: localhost\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n\r\n", KNodeBufferEncoding.UTF8))
            expect(withTimeout(5_000L) { s2Closed.await() }).toContain("400")
            s2.destroy()

            // 3. Standard HTTP POST exercises PrefixedNetSocket forwarding
            val postBodyDef = CompletableDeferred<String>()
            val postReq = KNodeHttp.request("http://127.0.0.1:$port/") { res ->
                val out = StringBuilder()
                res.onData { b -> out.append(b.toString(KNodeBufferEncoding.UTF8)) }
                res.onEnd { if (!postBodyDef.isCompleted) postBodyDef.complete(out.toString()) }
            }
            postReq.setHeader("Content-Type", "text/plain")
            postReq.end(KNodeBuffer.from("hello-prefixed", KNodeBufferEncoding.UTF8))
            expect(withTimeout(5_000L) { postBodyDef.await() }).toBe("echo:hello-prefixed")
        } finally {
            wsHttp.close().await()
        }

        // 4. WebSocketConnection CLOSED-state rejection guards
        val wsSrv = WebSocketServer(WebSocketServerOptions(host = "127.0.0.1", port = 0, loop = loop))
        val connDef = CompletableDeferred<WebSocketConnection>()
        wsSrv.onConnection { conn, _ -> if (!connDef.isCompleted) connDef.complete(conn) }
        val wsPort = wsSrv.listenAwait()
        val wsClient = WebSocketClient(WebSocketClientOptions(url = "ws://127.0.0.1:$wsPort/", loop = loop))
        try {
            wsClient.connectAwait()
            val conn = withTimeout(5_000L) { connDef.await() }
            wsClient.closeAwait()
            conn.terminate()
            expect.suspending { conn.sendAwait("closed") }.rejects.toThrow(WsException::class)
            expect.suspending { conn.ping().await() }.rejects.toThrow(WsException::class)
            expect.suspending { conn.pong().await() }.rejects.toThrow(WsException::class)
        } finally {
            wsClient.terminate()
            wsSrv.closeAwait()
        }
    }
}
