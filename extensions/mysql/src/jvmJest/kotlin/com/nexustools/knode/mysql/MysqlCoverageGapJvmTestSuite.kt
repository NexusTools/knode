package com.nexustools.knode.mysql

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.modules.crypto.KNodeCrypto
import com.nexustools.knode.modules.net.KNodeNet
import com.nexustools.knode.modules.stream.Duplex
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.promise.KNodePromiseResolvers
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.delay
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLEngineResult

private suspend fun generateGapCert(cn: String = "localhost"): Triple<String, String, String> {
    val kp = KNodeCrypto.generateKeyPair("rsa", KNodeKeyPairOptions(modulusLength = 2048)).await()
    fun extractDer(pem: String): ByteArray {
        val b64 = pem.replace("\r\n", "\n").lineSequence()
            .filter { !it.startsWith("-----") && it.isNotBlank() }.joinToString("")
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
        out[0] = tag.toByte(); lb.copyInto(out, 1); content.copyInto(out, 1 + lb.size)
        return out
    }
    val spkiDer = extractDer(kp.publicKeyPem)
    val algSha256Rsa = tlv(0x30, tlv(0x06, byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B)) + byteArrayOf(0x05, 0x00))
    val version = tlv(0xA0, byteArrayOf(0x02, 0x01, 0x02))
    val serial = tlv(0x02, byteArrayOf(0x01, 0x22, 0x33, 0x44))
    val rdnCn = tlv(0x31, tlv(0x30, tlv(0x06, byteArrayOf(0x55, 0x04, 0x03)) + tlv(0x0C, cn.encodeToByteArray())))
    val name = tlv(0x30, rdnCn)
    val validity = tlv(0x30, tlv(0x17, "250101000000Z".encodeToByteArray()) + tlv(0x17, "350101000000Z".encodeToByteArray()))
    val sanVal = tlv(0x30, tlv(0x82, cn.encodeToByteArray()) + tlv(0x87, byteArrayOf(127, 0, 0, 1)))
    val sanExt = tlv(0x30, tlv(0x06, byteArrayOf(0x55, 0x1D, 0x11)) + tlv(0x04, sanVal))
    val bcExt = tlv(0x30, tlv(0x06, byteArrayOf(0x55, 0x1D, 0x13)) + tlv(0x01, byteArrayOf(0xFF.toByte())) + tlv(0x04, tlv(0x30, byteArrayOf(0x01, 0x01, 0xFF.toByte()))))
    val exts = tlv(0xA3, tlv(0x30, bcExt + sanExt))
    val tbs = tlv(0x30, version + serial + algSha256Rsa + name + validity + name + spkiDer + exts)
    val sig = KNodeCrypto.sign("sha256", KNodeBuffer.wrap(tbs), kp.privateKeyPem).toByteArray()
    val certDer = tlv(0x30, tbs + algSha256Rsa + tlv(0x03, byteArrayOf(0x00) + sig))
    val b64 = KNodeBuffer.wrap(certDer).toString(KNodeBufferEncoding.BASE64)
    val certPem = buildString {
        append("-----BEGIN CERTIFICATE-----\n")
        for (i in b64.indices step 64) append(b64, i, minOf(i + 64, b64.length)).append('\n')
        append("-----END CERTIFICATE-----\n")
    }
    return Triple(certPem, kp.privateKeyPem, kp.publicKeyPem)
}

private fun extractPkcs1Pem(pkcs8Pem: String): String {
    val b64 = pkcs8Pem.replace("\r\n", "\n").lineSequence()
        .filter { !it.startsWith("-----") && it.isNotBlank() }.joinToString("")
    val der = KNodeBuffer.from(b64, KNodeBufferEncoding.BASE64).toByteArray()
    fun readLen(pos: Int): Pair<Int, Int> {
        val b = der[pos].toInt() and 0xFF
        if ((b and 0x80) == 0) return b to (pos + 1)
        val n = b and 0x7F
        var acc = 0
        for (i in 0 until n) acc = (acc shl 8) or (der[pos + 1 + i].toInt() and 0xFF)
        return acc to (pos + 1 + n)
    }
    var p = readLen(1).second
    val (verLen, verStart) = readLen(p + 1)
    p = verStart + verLen
    val (algLen, algStart) = readLen(p + 1)
    p = algStart + algLen
    val (octLen, octStart) = readLen(p + 1)
    val pkcs1 = der.copyOfRange(octStart, octStart + octLen)
    val pkcs1B64 = KNodeBuffer.wrap(pkcs1).toString(KNodeBufferEncoding.BASE64)
    return "-----BEGIN RSA PRIVATE KEY-----\n$pkcs1B64\n-----END RSA PRIVATE KEY-----\n"
}

private class GapTlsServerDuplex(
    private val transport: KNodeDuplex,
    private val engine: SSLEngine,
    private val loop: KNodeEventLoop
) : Duplex(KNodeStreamOptions(autoDestroy = false), allowHalfOpen = false) {
    private val lock = KNodePlatformLock()
    private var netInBuf = ByteBuffer.allocate(32768)
    private var appOutBuf = ByteBuffer.allocate(32768)
    private var completed = false
    private var readyResolvers: KNodePromiseResolvers<KNodeDuplex>? = null
    private val disposables = mutableListOf<KNodeDisposable>()

    fun start(initialBytes: ByteArray): KNodePromise<KNodeDuplex> {
        val r = KNodePromise.withResolvers<KNodeDuplex>(loop)
        readyResolvers = r
        if (initialBytes.isNotEmpty()) appendIn(initialBytes)
        disposables.add(transport.onData { buf -> appendIn(buf.toByteArray()); drive() })
        disposables.add(transport.onError { err -> readyResolvers?.reject(err); destroyStream(err) })
        disposables.add(transport.onEnd { push(null) })
        engine.beginHandshake()
        drive()
        return r.promise
    }

    override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> {
        val raw = chunk.toByteArray()
        if (raw.isEmpty()) return KNodePromise.resolve(Unit, loop)
        val src = ByteBuffer.wrap(raw)
        val outList = mutableListOf<ByteArray>()
        lock.withLock {
            while (src.hasRemaining()) {
                val out = ByteBuffer.allocate(engine.session.packetBufferSize.coerceAtLeast(16384))
                engine.wrap(src, out)
                out.flip()
                if (out.hasRemaining()) {
                    val arr = ByteArray(out.remaining()); out.get(arr); outList.add(arr)
                }
            }
        }
        for (a in outList) transport.write(KNodeBuffer.wrap(a))
        return transport.flush()
    }

    override fun finalWrite(): KNodePromise<Unit> = transport.end()

    override fun dispose() {
        disposables.forEach { it.dispose() }
        disposables.clear()
        super.dispose()
        transport.dispose()
    }

    private fun appendIn(bytes: ByteArray) {
        lock.withLock {
            netInBuf.flip()
            val needed = netInBuf.remaining() + bytes.size
            val next = ByteBuffer.allocate(maxOf(netInBuf.capacity(), needed * 2))
            next.put(netInBuf); next.put(bytes)
            netInBuf = next
        }
    }

    private fun drive() {
        val outPackets = mutableListOf<ByteArray>()
        val appPackets = mutableListOf<ByteArray>()
        var notifyReady = false
        lock.withLock {
            var more = true
            while (more) {
                more = false
                when (engine.handshakeStatus) {
                    SSLEngineResult.HandshakeStatus.NEED_TASK -> {
                        var t = engine.delegatedTask
                        while (t != null) { t.run(); t = engine.delegatedTask }
                        more = true
                    }
                    SSLEngineResult.HandshakeStatus.NEED_WRAP -> {
                        val out = ByteBuffer.allocate(engine.session.packetBufferSize.coerceAtLeast(32768))
                        val res = engine.wrap(EMPTY, out); out.flip()
                        if (out.hasRemaining()) { val a = ByteArray(out.remaining()); out.get(a); outPackets.add(a) }
                        if (res.handshakeStatus == SSLEngineResult.HandshakeStatus.FINISHED) { completed = true; notifyReady = true }
                        if (res.handshakeStatus != SSLEngineResult.HandshakeStatus.NEED_WRAP || out.position() > 0) more = true
                    }
                    SSLEngineResult.HandshakeStatus.NEED_UNWRAP -> {
                        netInBuf.flip()
                        if (!netInBuf.hasRemaining()) {
                            netInBuf.compact()
                        } else {
                            val res = engine.unwrap(netInBuf, appOutBuf); netInBuf.compact(); appOutBuf.flip()
                            if (appOutBuf.hasRemaining()) { val a = ByteArray(appOutBuf.remaining()); appOutBuf.get(a); appPackets.add(a) }
                            appOutBuf.compact()
                            if (res.handshakeStatus == SSLEngineResult.HandshakeStatus.FINISHED) { completed = true; notifyReady = true }
                            if (res.status == SSLEngineResult.Status.OK) more = true
                        }
                    }
                    SSLEngineResult.HandshakeStatus.FINISHED -> { completed = true; notifyReady = true }
                    SSLEngineResult.HandshakeStatus.NOT_HANDSHAKING -> {
                        if (!completed) { completed = true; notifyReady = true }
                        netInBuf.flip()
                        while (netInBuf.hasRemaining()) {
                            val res = engine.unwrap(netInBuf, appOutBuf); appOutBuf.flip()
                            if (appOutBuf.hasRemaining()) { val a = ByteArray(appOutBuf.remaining()); appOutBuf.get(a); appPackets.add(a) }
                            appOutBuf.compact()
                            if (res.status != SSLEngineResult.Status.OK) break
                        }
                        netInBuf.compact()
                    }
                    else -> Unit
                }
            }
        }
        for (o in outPackets) transport.write(KNodeBuffer.wrap(o))
        if (notifyReady) { val r = readyResolvers; readyResolvers = null; r?.resolve(this) }
        for (p in appPackets) push(KNodeBuffer.wrap(p))
    }

    companion object {
        private val EMPTY = ByteBuffer.allocate(0)
    }
}

private class GapMockMysqlServer(
    private val loop: KNodeEventLoop,
    private val certPem: String?,
    private val keyPem: String?,
    private val advertiseSsl: Boolean = true,
    private val closeDuringTlsHandshake: Boolean = false,
    private val stallQueries: Boolean = false,
    private val failRollback: Boolean = false
) {
    private val server = KNodeNet.createServer { sock -> handleClient(sock) }
    val activeClientSockets = mutableListOf<KNodeDuplex>()

    suspend fun listen(): Int {
        val r = KNodePromise.withResolvers<Int>(loop)
        server.onListening { r.resolve(server.address()!!.port) }
        server.onError { err -> r.reject(err) }
        server.listen(KNodeNetListenOptions(port = 0, host = "127.0.0.1"))
        return r.promise.await()
    }

    suspend fun close() {
        server.close().await()
    }

    private fun handleClient(initialSock: KNodeDuplex) {
        activeClientSockets.add(initialSock)
        val scramble = ByteArray(20) { (it + 1).toByte() }
        var caps = MysqlCapabilities.CLIENT_LONG_PASSWORD or
            MysqlCapabilities.CLIENT_PROTOCOL_41 or
            MysqlCapabilities.CLIENT_TRANSACTIONS or
            MysqlCapabilities.CLIENT_SECURE_CONNECTION or
            MysqlCapabilities.CLIENT_PLUGIN_AUTH or
            MysqlCapabilities.CLIENT_PLUGIN_AUTH_LENENC_CLIENT_DATA or
            MysqlCapabilities.CLIENT_DEPRECATE_EOF
        if (advertiseSsl) caps = caps or MysqlCapabilities.CLIENT_SSL

        val out = mutableListOf<Byte>(10)
        MysqlWireCodec.writeNullTerminatedString(out, "8.4.0-tls-gap")
        MysqlWireCodec.appendInt32LE(out, 4242)
        for (i in 0 until 8) out.add(scramble[i])
        out.add(0)
        MysqlWireCodec.appendInt16LE(out, caps and 0xFFFF)
        out.add(MysqlCharset.UTF8MB4_0900_AI_CI.id.toByte())
        MysqlWireCodec.appendInt16LE(out, MysqlCapabilities.SERVER_STATUS_AUTOCOMMIT)
        MysqlWireCodec.appendInt16LE(out, (caps ushr 16) and 0xFFFF)
        out.add(21)
        for (i in 0 until 10) out.add(0)
        for (i in 8 until 20) out.add(scramble[i])
        out.add(0)
        MysqlWireCodec.writeNullTerminatedString(out, "caching_sha2_password")
        val (hsFrame, _) = MysqlWireCodec.framePayload(out.toByteArray(), 0)
        initialSock.write(KNodeBuffer.wrap(hsFrame))

        var sock = initialSock
        var assembler = MysqlWireCodec.FrameAssembler()
        var sslActive = false
        var stage = 0
        var sub: KNodeDisposable? = null

        fun sendPayload(payload: ByteArray, seq: Int) {
            val (framed, _) = MysqlWireCodec.framePayload(payload, seq)
            sock.write(KNodeBuffer.wrap(framed))
        }

        fun sendOk(seq: Int, statusFlags: Int = MysqlCapabilities.SERVER_STATUS_AUTOCOMMIT) {
            val o = mutableListOf<Byte>(0x00, 0, 0)
            MysqlWireCodec.appendInt16LE(o, statusFlags)
            MysqlWireCodec.appendInt16LE(o, 0)
            sendPayload(o.toByteArray(), seq)
        }

        lateinit var attach: (KNodeDuplex) -> Unit
        fun processPackets() {
            while (true) {
                val pkt = assembler.nextPacket() ?: break
                val nextSeq = (pkt.sequenceId + 1) and 0xFF
                when (stage) {
                    0 -> {
                        val clientCaps = MysqlWireCodec.readInt32LE(pkt.payload, 0)
                        if (!sslActive && pkt.payload.size == 32 &&
                            MysqlCapabilities.hasFlag(clientCaps, MysqlCapabilities.CLIENT_SSL)
                        ) {
                            if (closeDuringTlsHandshake) {
                                sock.close()
                                return
                            }
                            sub?.dispose()
                            sock.pause()
                            val b64 = certPem!!.replace("\r\n", "\n").lineSequence()
                                .filter { !it.startsWith("-----") && it.isNotBlank() }.joinToString("")
                            val certDer = KNodeBuffer.from(b64, KNodeBufferEncoding.BASE64).toByteArray()
                            val cert = CertificateFactory.getInstance("X.509")
                                .generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate
                            val pkB64 = keyPem!!.replace("\r\n", "\n").lineSequence()
                                .filter { !it.startsWith("-----") && it.isNotBlank() }.joinToString("")
                            val priv = KeyFactory.getInstance("RSA")
                                .generatePrivate(PKCS8EncodedKeySpec(KNodeBuffer.from(pkB64, KNodeBufferEncoding.BASE64).toByteArray()))
                            val ks = KeyStore.getInstance("PKCS12").apply {
                                load(null, charArrayOf())
                                setKeyEntry("srv", priv, charArrayOf(), arrayOf(cert))
                            }
                            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
                                .apply { init(ks, charArrayOf()) }
                            val sslCtx = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }
                            val engine = sslCtx.createSSLEngine().apply { useClientMode = false }
                            val leftover = assembler.drainUnconsumed()
                            GapTlsServerDuplex(sock, engine, loop).start(leftover).then { upgraded ->
                                sock = upgraded
                                sslActive = true
                                assembler = MysqlWireCodec.FrameAssembler()
                                attach(upgraded)
                            }
                            return
                        }
                        stage = 1
                        sendPayload(byteArrayOf(0x01, 0x03), nextSeq)
                        sendOk(nextSeq + 1)
                    }
                    else -> {
                        val cmd = pkt.payload[0].toInt() and 0xFF
                        if (cmd == 0x01) {
                            sock.close()
                        } else if (cmd == 0x0E) {
                            sendOk(1)
                        } else if (cmd == 0x03) {
                            if (stallQueries) return
                            val sql = pkt.payload.decodeToString(1, pkt.payload.size)
                            if (sql == "PING_NO_BS") {
                                sendOk(1, MysqlCapabilities.SERVER_STATUS_NO_BACKSLASH_ESCAPES)
                            } else if (failRollback && sql.equals("ROLLBACK", ignoreCase = true)) {
                                val errBody = mutableListOf<Byte>(0xFF.toByte())
                                MysqlWireCodec.appendInt16LE(errBody, 1234)
                                errBody.add('#'.code.toByte())
                                "HY000".encodeToByteArray().forEach { errBody.add(it) }
                                "rollback failed".encodeToByteArray().forEach { errBody.add(it) }
                                sendPayload(errBody.toByteArray(), 1)
                            } else if (sql.equals("BEGIN", ignoreCase = true) ||
                                sql.equals("START TRANSACTION", ignoreCase = true) ||
                                sql.equals("COMMIT", ignoreCase = true)
                            ) {
                                sendOk(1)
                            } else {
                                // Echo SQL length back in a single column row (works for >65KB TLS writes)
                                sendPayload(byteArrayOf(1), 1)
                                val col = mutableListOf<Byte>()
                                MysqlWireCodec.writeLenEncString(col, "def")
                                MysqlWireCodec.writeLenEncString(col, "db")
                                MysqlWireCodec.writeLenEncString(col, "t")
                                MysqlWireCodec.writeLenEncString(col, "t")
                                MysqlWireCodec.writeLenEncString(col, "len")
                                MysqlWireCodec.writeLenEncString(col, "len")
                                MysqlWireCodec.writeLenEncInt(col, 0x0C)
                                MysqlWireCodec.appendInt16LE(col, 63)
                                MysqlWireCodec.appendInt32LE(col, 11)
                                col.add(MysqlColumnType.LONG.code.toByte())
                                MysqlWireCodec.appendInt16LE(col, 0)
                                col.add(0)
                                MysqlWireCodec.appendInt16LE(col, 0)
                                sendPayload(col.toByteArray(), 2)
                                val row = mutableListOf<Byte>()
                                MysqlWireCodec.writeLenEncString(row, sql.length.toString())
                                sendPayload(row.toByteArray(), 3)
                                sendPayload(byteArrayOf(0xFE.toByte(), 0, 0, 2, 0, 0, 0), 4)
                            }
                        } else if (cmd == 0x16) {
                            val prep = ByteArray(12); prep[0] = 0x00; MysqlWireCodec.writeUInt32LE(prep, 1, 9)
                            prep[5] = 1; prep[7] = 1
                            sendPayload(prep, 1)
                            val col = mutableListOf<Byte>()
                            MysqlWireCodec.writeLenEncString(col, "def"); MysqlWireCodec.writeLenEncString(col, "db")
                            MysqlWireCodec.writeLenEncString(col, "t"); MysqlWireCodec.writeLenEncString(col, "t")
                            MysqlWireCodec.writeLenEncString(col, "c"); MysqlWireCodec.writeLenEncString(col, "c")
                            MysqlWireCodec.writeLenEncInt(col, 0x0C); MysqlWireCodec.appendInt16LE(col, 63)
                            MysqlWireCodec.appendInt32LE(col, 11); col.add(MysqlColumnType.LONG.code.toByte())
                            MysqlWireCodec.appendInt16LE(col, 0); col.add(0); MysqlWireCodec.appendInt16LE(col, 0)
                            sendPayload(col.toByteArray(), 2)
                            sendPayload(col.toByteArray(), 3)
                        } else if (cmd == 0x17) {
                            sendPayload(byteArrayOf(1), 1)
                            val col = mutableListOf<Byte>()
                            MysqlWireCodec.writeLenEncString(col, "def"); MysqlWireCodec.writeLenEncString(col, "db")
                            MysqlWireCodec.writeLenEncString(col, "t"); MysqlWireCodec.writeLenEncString(col, "t")
                            MysqlWireCodec.writeLenEncString(col, "c"); MysqlWireCodec.writeLenEncString(col, "c")
                            MysqlWireCodec.writeLenEncInt(col, 0x0C); MysqlWireCodec.appendInt16LE(col, 63)
                            MysqlWireCodec.appendInt32LE(col, 11); col.add(MysqlColumnType.LONG.code.toByte())
                            MysqlWireCodec.appendInt16LE(col, 0); col.add(0); MysqlWireCodec.appendInt16LE(col, 0)
                            sendPayload(col.toByteArray(), 2)
                            val bin = mutableListOf<Byte>(0x00, 0x00); MysqlWireCodec.appendInt32LE(bin, 123)
                            sendPayload(bin.toByteArray(), 3)
                            sendPayload(byteArrayOf(0xFE.toByte(), 0, 0, 2, 0, 0, 0), 4)
                        } else if (cmd == 0x19) {
                            // COM_STMT_CLOSE has no server response in the MySQL wire protocol
                        } else {
                            sendOk(1)
                        }
                    }
                }
            }
        }

        attach = { activeSock ->
            sub?.dispose()
            sub = activeSock.onData { buf ->
                assembler.feed(buf.toByteArray())
                processPackets()
            }
        }
        attach(initialSock)
    }
}

@JestSuite
val mysqlCoverageGapJvmSuite: JestSuiteNode = jestSuite("MysqlCoverageGapJvm") {
    describe("KNodeTlsUpgrade modes, client PKCS1/PKCS8 certs, large TLS writes, and handshake failures") {
        it("supports VERIFY_CA with PKCS1 client key, REQUIRED rejectUnauthorized=false, large >80KB TLS query, and version bounds", timeoutMs = 30_000L) {
            val loop = KNodeEventLoop.current()
            val (certPem, keyPem, pubPem) = generateGapCert("localhost")
            val pkcs1Pem = extractPkcs1Pem(keyPem)
            val mock = GapMockMysqlServer(loop, certPem, keyPem, advertiseSsl = true)
            val port = mock.listen()
            try {
                // VERIFY_CA + client cert + PKCS#1 RSA PRIVATE KEY + TLS version bounds
                val connVerifyCa = MysqlConnection(
                    options = MysqlConnectOptions(
                        host = "127.0.0.1",
                        port = port,
                        user = "u",
                        password = "pw",
                        security = MysqlSecurityMode.VERIFY_CA,
                        tlsOptions = KNodeTlsConnectOptions(
                            ca = listOf(KNodeBuffer.from(certPem)),
                            cert = KNodeBuffer.from(certPem),
                            key = KNodeBuffer.from(pkcs1Pem),
                            minVersion = "TLSv1.2",
                            maxVersion = "TLSv1.3",
                            rejectUnauthorized = true
                        )
                    ),
                    eventLoop = loop
                )
                connVerifyCa.connectAwait()
                expect(connVerifyCa.isTlsActive).toBe(true)
                expect(connVerifyCa.connectionId).toBe(4242L)
                expect(connVerifyCa.serverCapabilities).toBeGreaterThan(0)
                expect(connVerifyCa.negotiatedCapabilities).toBeGreaterThan(0)

                // Large >80KB SQL query over TLS (exercises EngineTlsDuplex multi-record wrap/unwrap)
                val bigSql = "SELECT '${"X".repeat(85_000)}'"
                val bigRs = connVerifyCa.queryAwait(bigSql)
                expect(bigRs.rows[0].getInt("len")).toBe(bigSql.length)

                // NO_BACKSLASH_ESCAPES mode & control character escaping
                connVerifyCa.queryAwait("PING_NO_BS")
                expect(connVerifyCa.escape("a'b")).toBe("'a''b'")
                connVerifyCa.endAwait()
                expect(connVerifyCa.isConnected).toBe(false)

                // REQUIRED with rejectUnauthorized=false (anonymous TrustManager) & PKCS#8 key
                val connReq = MysqlConnection(
                    options = MysqlConnectOptions(
                        host = "127.0.0.1",
                        port = port,
                        user = "u",
                        password = "pw",
                        security = MysqlSecurityMode.REQUIRED,
                        tlsOptions = KNodeTlsConnectOptions(
                            cert = KNodeBuffer.from(certPem),
                            key = KNodeBuffer.from(keyPem),
                            rejectUnauthorized = false
                        )
                    ),
                    eventLoop = loop
                )
                connReq.connectAwait()
                expect(connReq.isTlsActive).toBe(true)
                expect(connReq.escape("\u0000\b\n\r\t\u001A\"\\")).toContain("\\0\\b\\n\\r\\t\\Z\\\"\\\\")
                expect { connReq.escape(Float.NaN) }.toThrow(MysqlException::class)
                connReq.destroyAwait()
            } finally {
                mock.close()
            }
        }

        it("handles PREFERRED/REQUIRED without server SSL, abrupt TLS close, query timeout, and preset RSA key", timeoutMs = 30_000L) {
            val loop = KNodeEventLoop.current()
            val (certPem, keyPem, pubPem) = generateGapCert("localhost")

            // Server without CLIENT_SSL
            val noSslMock = GapMockMysqlServer(loop, null, null, advertiseSsl = false)
            val noSslPort = noSslMock.listen()
            try {
                // REQUIRED must reject when server lacks CLIENT_SSL
                val reqFail = MysqlConnection(
                    MysqlConnectOptions(host = "127.0.0.1", port = noSslPort, security = MysqlSecurityMode.REQUIRED),
                    eventLoop = loop
                )
                expect.suspending { reqFail.connectAwait() }.rejects.toThrow("CLIENT_SSL")

                // PREFERRED falls back cleanly to plaintext + preset serverRsaPublicKeyPem
                val prefConn = MysqlConnection(
                    MysqlConnectOptions(
                        host = "127.0.0.1",
                        port = noSslPort,
                        security = MysqlSecurityMode.PREFERRED,
                        serverRsaPublicKeyPem = pubPem
                    ),
                    eventLoop = loop
                )
                prefConn.connectAwait()
                expect(prefConn.isTlsActive).toBe(false)
                // Transaction query(sql, params), executeAwait, prepareAwait, and vararg prepared execute
                prefConn.transaction { tx ->
                    tx.queryAwait("SELECT ?", listOf("a"))
                    tx.executeAwait("SELECT ?", listOf(1))
                    val st = tx.prepareAwait("SELECT ?")
                    expect(st.executeAwait(7).rows[0].getInt(0)).toBe(123)
                    st.closeAwait()
                }
                val closedStmt = prefConn.prepareAwait("SELECT ?")
                closedStmt.closeAwait()
                val errStream = closedStmt.executeStream(listOf(1))
                var closedStreamErr: Throwable? = null
                errStream.onError { closedStreamErr = it }
                expect.suspending { errStream.awaitCompletion() }.rejects.toThrow("already closed")
                expect(closedStreamErr?.message ?: "").toContain("already closed")
                prefConn.endAwait()
            } finally {
                noSslMock.close()
            }

            // Abrupt TLS socket close during handshake
            val abortTlsMock = GapMockMysqlServer(loop, certPem, keyPem, advertiseSsl = true, closeDuringTlsHandshake = true)
            val abortPort = abortTlsMock.listen()
            try {
                val abortConn = MysqlConnection(
                    MysqlConnectOptions(
                        host = "127.0.0.1",
                        port = abortPort,
                        security = MysqlSecurityMode.REQUIRED,
                        tlsOptions = KNodeTlsConnectOptions(rejectUnauthorized = false)
                    ),
                    eventLoop = loop
                )
                expect.suspending { abortConn.connectAwait() }.rejects.toThrow()
            } finally {
                abortTlsMock.close()
            }

            // Query timeout path
            val stallMock = GapMockMysqlServer(loop, null, null, advertiseSsl = false, stallQueries = true)
            val stallPort = stallMock.listen()
            try {
                val stallConn = MysqlConnection(
                    MysqlConnectOptions(
                        host = "127.0.0.1",
                        port = stallPort,
                        security = MysqlSecurityMode.DISABLED,
                        queryTimeoutMs = 40L
                    ),
                    eventLoop = loop
                )
                stallConn.connectAwait()
                expect.suspending { stallConn.queryAwait("SELECT 1") }.rejects.toThrow("Timed out")
                stallConn.destroyAwait()
            } finally {
                stallMock.close()
            }
        }
    }

    describe("MysqlPool Lease helpers, idle eviction, testOnBorrow recycle, drop wakeup, and end rejection") {
        it("exercises Lease wrappers, idleTimeoutMs eviction, testOnBorrow recycle, and end() waiter rejection", timeoutMs = 30_000L) {
            val loop = KNodeEventLoop.current()
            val mock = GapMockMysqlServer(loop, null, null, advertiseSsl = false)
            val port = mock.listen()
            try {
                val pool = MysqlPool(
                    options = MysqlConnectOptions(
                        host = "127.0.0.1",
                        port = port,
                        user = "p",
                        password = "pw",
                        security = MysqlSecurityMode.DISABLED,
                        maxConnections = 2,
                        minIdle = 0,
                        idleTimeoutMs = 50L,
                        testOnBorrow = true
                    ),
                    eventLoop = loop
                )

                val lease = pool.acquireAwait()
                expect(lease.isReleased).toBe(false)
                expect(lease.queryAwait("SELECT 'hi'").rows[0].getInt("len")).toBe(11)
                expect(lease.queryAwait("SELECT ?", listOf("abc")).rows[0].getInt("len")).toBe(12)
                expect(lease.executeAwait("SELECT ?", listOf(5)).rows[0].getInt(0)).toBe(123)
                lease.release()
                expect(lease.isReleased).toBe(true)

                expect(pool.queryAwait("SELECT ?", listOf("xy")).rows[0].getInt("len")).toBe(11)
                expect(pool.totalCount).toBe(1)

                // Wait for idleTimeoutMs eviction
                delay(150L)
                expect(pool.idleCount).toBe(0)

                // testOnBorrow broken-connection recycle: acquire, release, close underlying socket, borrow again
                val l2 = pool.acquireAwait()
                var droppedCloseFired = false
                l2.connection.onClose { droppedCloseFired = true }
                l2.release()
                mock.activeClientSockets.last().close()
                var waitTries = 0
                while (!droppedCloseFired && waitTries++ < 50) {
                    delay(10L)
                }
                expect(droppedCloseFired).toBe(true)
                val l3 = pool.acquireAwait()
                expect(l3.connection.isConnected).toBe(true)
                l3.release()

                // endAwait while a waiter is queued rejects the waiter
                val hold1 = pool.acquireAwait()
                val hold2 = pool.acquireAwait()
                val queuedWaiter = pool.getConnection()
                expect(pool.queuedCount).toBe(1)
                pool.endAwait()
                expect(queuedWaiter).rejects.toThrow("pool closed")
                hold1.release()
                hold2.release()
            } finally {
                mock.close()
            }

            // Failed createFreshConnection pumps queued waiter
            val deadMock = GapMockMysqlServer(loop, null, null, advertiseSsl = false)
            val deadPort = deadMock.listen()
            deadMock.close()
            val deadPool = MysqlPool(
                MysqlConnectOptions(
                    host = "127.0.0.1",
                    port = deadPort,
                    security = MysqlSecurityMode.DISABLED,
                    maxConnections = 1,
                    queueLimit = 2,
                    connectTimeoutMs = 200L
                ),
                eventLoop = loop
            )
            val p1 = deadPool.getConnection()
            val p2 = deadPool.getConnection()
            expect(p1).rejects.toThrow()
            expect(p2).rejects.toThrow()
            deadPool.endAwait()
        }

        it("MysqlConnection.transaction reports rollback failures on error listeners while rethrowing the primary failure") {
            val loop = KNodeEventLoop.current()
            val mock = GapMockMysqlServer(loop, null, null, advertiseSsl = false, failRollback = true)
            val port = mock.listen()
            val conn = MysqlConnection(
                MysqlConnectOptions(
                    host = "127.0.0.1",
                    port = port,
                    user = "root",
                    password = "",
                    database = "test",
                    security = MysqlSecurityMode.DISABLED
                ),
                eventLoop = loop
            )
            val emittedErrors = mutableListOf<Throwable>()
            conn.on("error") { args ->
                val err = args.firstOrNull() as? Throwable
                if (err != null) emittedErrors.add(err)
            }
            try {
                conn.connectAwait()
                var caught: Throwable? = null
                try {
                    conn.transaction {
                        throw IllegalArgumentException("primary-tx-failure")
                    }
                } catch (err: IllegalArgumentException) {
                    caught = err
                }
                expect(caught?.message).toBe("primary-tx-failure")
                expect(emittedErrors.any { it.message?.contains("rollback failed") == true }).toBe(true)
                conn.endAwait()
            } finally {
                mock.close()
            }
        }
    }
}
