package com.nexustools.knode.mysql

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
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
import kotlinx.coroutines.coroutineScope
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import javax.crypto.Cipher
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLEngineResult

private suspend fun runMysqlLoop(block: suspend (KNodeEventLoop) -> Unit) {
    block(KNodeEventLoop.current())
}

private suspend fun generateRsaAndSelfSignedCert(cn: String = "localhost"): Triple<String, String, String> {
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
    val serial = tlv(0x02, byteArrayOf(0x01, 0x55, 0x66, 0x77))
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
        for (i in b64.indices step 64) {
            append(b64, i, minOf(i + 64, b64.length)).append('\n')
        }
        append("-----END CERTIFICATE-----\n")
    }
    return Triple(certPem, kp.privateKeyPem, kp.publicKeyPem)
}

private fun parsePrivateKeyFromPem(pem: String): PrivateKey {
    val b64 = pem.replace("\r\n", "\n").lineSequence()
        .filter { !it.startsWith("-----") && it.isNotBlank() }
        .joinToString("")
    val der = KNodeBuffer.from(b64, KNodeBufferEncoding.BASE64).toByteArray()
    return KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(der))
}

private class MockServerTlsDuplex(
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
        disposables.add(transport.onData { buf ->
            appendIn(buf.toByteArray())
            drive()
        })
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
                    val arr = ByteArray(out.remaining())
                    out.get(arr)
                    outList.add(arr)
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
            next.put(netInBuf)
            next.put(bytes)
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
                        val res = engine.wrap(EMPTY, out)
                        out.flip()
                        if (out.hasRemaining()) {
                            val a = ByteArray(out.remaining()); out.get(a); outPackets.add(a)
                        }
                        if (res.handshakeStatus == SSLEngineResult.HandshakeStatus.FINISHED) {
                            completed = true; notifyReady = true
                        }
                        if (res.handshakeStatus != SSLEngineResult.HandshakeStatus.NEED_WRAP || out.position() > 0) more = true
                    }
                    SSLEngineResult.HandshakeStatus.NEED_UNWRAP -> {
                        netInBuf.flip()
                        if (!netInBuf.hasRemaining()) {
                            netInBuf.compact()
                        } else {
                            val res = engine.unwrap(netInBuf, appOutBuf)
                            netInBuf.compact()
                            appOutBuf.flip()
                            if (appOutBuf.hasRemaining()) {
                                val a = ByteArray(appOutBuf.remaining()); appOutBuf.get(a); appPackets.add(a)
                            }
                            appOutBuf.compact()
                            if (res.handshakeStatus == SSLEngineResult.HandshakeStatus.FINISHED) {
                                completed = true; notifyReady = true
                            }
                            if (res.status == SSLEngineResult.Status.OK) more = true
                        }
                    }
                    SSLEngineResult.HandshakeStatus.FINISHED -> { completed = true; notifyReady = true }
                    SSLEngineResult.HandshakeStatus.NOT_HANDSHAKING -> {
                        if (!completed) { completed = true; notifyReady = true }
                        netInBuf.flip()
                        while (netInBuf.hasRemaining()) {
                            val res = engine.unwrap(netInBuf, appOutBuf)
                            appOutBuf.flip()
                            if (appOutBuf.hasRemaining()) {
                                val a = ByteArray(appOutBuf.remaining()); appOutBuf.get(a); appPackets.add(a)
                            }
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
        if (notifyReady) {
            val r = readyResolvers; readyResolvers = null; r?.resolve(this)
        }
        for (p in appPackets) push(KNodeBuffer.wrap(p))
    }

    companion object {
        private val EMPTY = ByteBuffer.allocate(0)
    }
}

private class MockMysqlServer(
    private val loop: KNodeEventLoop,
    private val certPem: String,
    private val keyPem: String,
    private val publicKeyPem: String,
    private val expectedUser: String = "app",
    private val expectedPassword: String = "mypassword",
    private val forceFullAuthCacheMiss: Boolean = true
) {
    private var connIdCounter = 1L
    private val queryLog = mutableListOf<String>()
    private val connectionsAcceptedList = mutableListOf<Long>()
    private val server = KNodeNet.createServer { sock -> handleClient(sock) }
    private val privKey: PrivateKey = parsePrivateKeyFromPem(keyPem)

    val executedQueries: List<String> get() = queryLog.toList()
    val acceptedConnectionIds: List<Long> get() = connectionsAcceptedList.toList()

    suspend fun listen(): Int {
        val res = KNodePromise.withResolvers<Int>(loop)
        server.onListening {
            res.resolve(server.address()!!.port)
        }
        server.onError { err -> res.reject(err) }
        server.listen(KNodeNetListenOptions(port = 0, host = "127.0.0.1"))
        return res.promise.await()
    }

    suspend fun close() {
        server.close().await()
    }

    private fun handleClient(initialSock: KNodeDuplex) {
        val connId = connIdCounter++
        connectionsAcceptedList.add(connId)
        val scramble = ByteArray(20) { i -> ((connId * 13 + i + 1) and 0x7F).coerceAtLeast(1).toByte() }
        val caps = MysqlCapabilities.CLIENT_LONG_PASSWORD or
            MysqlCapabilities.CLIENT_PROTOCOL_41 or
            MysqlCapabilities.CLIENT_TRANSACTIONS or
            MysqlCapabilities.CLIENT_SECURE_CONNECTION or
            MysqlCapabilities.CLIENT_PLUGIN_AUTH or
            MysqlCapabilities.CLIENT_PLUGIN_AUTH_LENENC_CLIENT_DATA or
            MysqlCapabilities.CLIENT_DEPRECATE_EOF or
            MysqlCapabilities.CLIENT_SSL or
            MysqlCapabilities.CLIENT_CONNECT_WITH_DB

        val hs = buildHandshakeV10(connId, scramble, caps)
        val (hsFrame, _) = MysqlWireCodec.framePayload(hs, 0)
        initialSock.write(KNodeBuffer.wrap(hsFrame))

        var sock = initialSock
        var assembler = MysqlWireCodec.FrameAssembler()
        var stage = 0 // 0=HandshakeResp/SSLRequest, 1=FullAuthChoice, 2=FullAuthRSA/Cleartext, 3=Command
        var sslActive = false
        var expectedFastToken = MysqlAuthHandler.computeCachingSha2Scramble(expectedPassword, scramble)

        fun sendPayload(payload: ByteArray, seq: Int) {
            val (framed, _) = MysqlWireCodec.framePayload(payload, seq)
            sock.write(KNodeBuffer.wrap(framed))
        }

        fun sendOk(seq: Int, affectedRows: Long = 0L, insertId: Long = 0L) {
            val out = mutableListOf<Byte>()
            out.add(0x00)
            MysqlWireCodec.writeLenEncInt(out, affectedRows)
            MysqlWireCodec.writeLenEncInt(out, insertId)
            MysqlWireCodec.appendInt16LE(out, MysqlCapabilities.SERVER_STATUS_AUTOCOMMIT)
            MysqlWireCodec.appendInt16LE(out, 0)
            sendPayload(out.toByteArray(), seq)
        }

        fun sendColumnDef(name: String, type: MysqlColumnType, charset: Int, seq: Int) {
            val out = mutableListOf<Byte>()
            MysqlWireCodec.writeLenEncString(out, "def")
            MysqlWireCodec.writeLenEncString(out, "testdb")
            MysqlWireCodec.writeLenEncString(out, "items")
            MysqlWireCodec.writeLenEncString(out, "items")
            MysqlWireCodec.writeLenEncString(out, name)
            MysqlWireCodec.writeLenEncString(out, name)
            MysqlWireCodec.writeLenEncInt(out, 0x0C)
            MysqlWireCodec.appendInt16LE(out, charset)
            MysqlWireCodec.appendInt32LE(out, 255)
            out.add(type.code.toByte())
            MysqlWireCodec.appendInt16LE(out, 0)
            out.add(0)
            MysqlWireCodec.appendInt16LE(out, 0)
            sendPayload(out.toByteArray(), seq)
        }

        fun processCommand(pkt: MysqlWirePacket) {
            val p = pkt.payload
            val cmd = p[0].toInt() and 0xFF
            when (cmd) {
                0x0E -> sendOk(1) // COM_PING
                0x01 -> sock.close() // COM_QUIT
                0x03 -> { // COM_QUERY
                    val sql = p.decodeToString(1, p.size)
                    queryLog.add(sql)
                    when {
                        sql.startsWith("SELECT id, title", ignoreCase = true) -> {
                            sendPayload(byteArrayOf(2), 1) // 2 columns
                            sendColumnDef("id", MysqlColumnType.LONG, 63, 2)
                            sendColumnDef("title", MysqlColumnType.VAR_STRING, 255, 3)
                            val row1 = mutableListOf<Byte>()
                            MysqlWireCodec.writeLenEncString(row1, "101")
                            MysqlWireCodec.writeLenEncString(row1, "Alpha")
                            sendPayload(row1.toByteArray(), 4)
                            val row2 = mutableListOf<Byte>()
                            MysqlWireCodec.writeLenEncString(row2, "102")
                            MysqlWireCodec.writeLenEncString(row2, "Beta")
                            sendPayload(row2.toByteArray(), 5)
                            val eofOk = byteArrayOf(0xFE.toByte(), 0, 0, 2, 0, 0, 0)
                            sendPayload(eofOk, 6)
                        }
                        sql.startsWith("SELECT COUNT", ignoreCase = true) -> {
                            sendPayload(byteArrayOf(1), 1)
                            sendColumnDef("cnt", MysqlColumnType.LONGLONG, 63, 2)
                            val r = mutableListOf<Byte>()
                            MysqlWireCodec.writeLenEncString(r, "7")
                            sendPayload(r.toByteArray(), 3)
                            sendPayload(byteArrayOf(0xFE.toByte(), 0, 0, 2, 0, 0, 0), 4)
                        }
                        else -> sendOk(1, affectedRows = 1L, insertId = 99L)
                    }
                }
                0x16 -> { // COM_STMT_PREPARE
                    val sql = p.decodeToString(1, p.size)
                    queryLog.add("PREPARE:$sql")
                    val prepOk = ByteArray(12)
                    prepOk[0] = 0x00
                    MysqlWireCodec.writeUInt32LE(prepOk, 1, 7) // stmtId=7
                    prepOk[5] = 2; prepOk[6] = 0 // 2 cols
                    prepOk[7] = 1; prepOk[8] = 0 // 1 param
                    sendPayload(prepOk, 1)
                    sendColumnDef("?", MysqlColumnType.LONG, 63, 2)
                    sendColumnDef("id", MysqlColumnType.LONG, 63, 3)
                    sendColumnDef("note", MysqlColumnType.VAR_STRING, 255, 4)
                }
                0x17 -> { // COM_STMT_EXECUTE
                    // param at offset 11: [nullBitmap 1B][newParamsFlag 1B][type 2B][int32 arg]
                    val paramVal = MysqlWireCodec.readInt32LE(p, p.size - 4)
                    queryLog.add("EXEC:$paramVal")
                    sendPayload(byteArrayOf(2), 1)
                    sendColumnDef("id", MysqlColumnType.LONG, 63, 2)
                    sendColumnDef("note", MysqlColumnType.VAR_STRING, 255, 3)
                    val binRow = mutableListOf<Byte>()
                    binRow.add(0x00)
                    binRow.add(0x00) // neither col null
                    MysqlWireCodec.appendInt32LE(binRow, paramVal)
                    MysqlWireCodec.writeLenEncString(binRow, "Prepared-$paramVal")
                    sendPayload(binRow.toByteArray(), 4)
                    sendPayload(byteArrayOf(0xFE.toByte(), 0, 0, 2, 0, 0, 0), 5)
                }
                0x19 -> Unit // COM_STMT_CLOSE
                else -> sendOk(1)
            }
        }

        var dataDisposable: KNodeDisposable? = null
        lateinit var attachHandler: (KNodeDuplex) -> Unit
        fun onPacketsAvailable() {
            while (true) {
                val pkt = assembler.nextPacket() ?: break
                val seqNext = (pkt.sequenceId + 1) and 0xFF
                when (stage) {
                    0 -> {
                        val clientCaps = MysqlWireCodec.readInt32LE(pkt.payload, 0)
                        if (!sslActive && pkt.payload.size == 32 && MysqlCapabilities.hasFlag(clientCaps, MysqlCapabilities.CLIENT_SSL)) {
                            dataDisposable?.dispose()
                            dataDisposable = null
                            sock.pause()
                            val sslCtx = buildServerSslContext(certPem, privKey)
                            val engine = sslCtx.createSSLEngine()
                            engine.useClientMode = false
                            val leftover = assembler.drainUnconsumed()
                            MockServerTlsDuplex(sock, engine, loop).start(leftover).then { upgraded ->
                                sock = upgraded
                                sslActive = true
                                assembler = MysqlWireCodec.FrameAssembler()
                                attachHandler(upgraded)
                            }
                            return
                        }
                        if (forceFullAuthCacheMiss) {
                            stage = if (sslActive) 2 else 1
                            sendPayload(byteArrayOf(0x01, 0x04), seqNext) // perform_full_authentication
                        } else {
                            stage = 3
                            sendPayload(byteArrayOf(0x01, 0x03), seqNext)
                            sendOk(seqNext + 1)
                        }
                    }
                    1 -> {
                        // Client requested RSA public key with 0x02
                        if (pkt.payload.size == 1 && pkt.payload[0] == 0x02.toByte()) {
                            stage = 2
                            val keyBytes = (publicKeyPem + "\u0000").encodeToByteArray()
                            val resp = ByteArray(1 + keyBytes.size)
                            resp[0] = 0x01
                            keyBytes.copyInto(resp, 1)
                            sendPayload(resp, seqNext)
                        }
                    }
                    2 -> {
                        if (sslActive) {
                            val clear = pkt.payload.decodeToString().trimEnd('\u0000')
                            if (clear == expectedPassword) {
                                stage = 3
                                sendOk(seqNext)
                            } else {
                                stage = 3
                                sendErr(sock, 1045, "Access denied", seqNext)
                            }
                        } else {
                            val cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-1AndMGF1Padding")
                            cipher.init(Cipher.DECRYPT_MODE, privKey)
                            val xored = cipher.doFinal(pkt.payload)
                            val plainBytes = ByteArray(xored.size) { i ->
                                (xored[i].toInt() xor scramble[i % scramble.size].toInt()).toByte()
                            }
                            val pwd = plainBytes.decodeToString().trimEnd('\u0000')
                            if (pwd == expectedPassword) {
                                stage = 3
                                sendOk(seqNext)
                            } else {
                                stage = 3
                                sendErr(sock, 1045, "Access denied (RSA)", seqNext)
                            }
                        }
                    }
                    else -> processCommand(pkt)
                }
            }
        }

        attachHandler = { activeSock ->
            dataDisposable?.dispose()
            dataDisposable = activeSock.onData { buf ->
                assembler.feed(buf.toByteArray())
                onPacketsAvailable()
            }
        }
        attachHandler(initialSock)
    }

    private fun buildHandshakeV10(connId: Long, scramble: ByteArray, caps: Int): ByteArray {
        val out = mutableListOf<Byte>()
        out.add(10)
        MysqlWireCodec.writeNullTerminatedString(out, "8.4.0-knode-mock")
        MysqlWireCodec.appendInt32LE(out, connId.toInt())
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
        return out.toByteArray()
    }

    private fun sendErr(sock: KNodeDuplex, code: Int, msg: String, seq: Int) {
        val out = mutableListOf<Byte>()
        out.add(0xFF.toByte())
        MysqlWireCodec.appendInt16LE(out, code)
        out.add('#'.code.toByte())
        for (b in "28000".encodeToByteArray()) out.add(b)
        for (b in msg.encodeToByteArray()) out.add(b)
        val (framed, _) = MysqlWireCodec.framePayload(out.toByteArray(), seq)
        sock.write(KNodeBuffer.wrap(framed))
    }

    private fun buildServerSslContext(certPem: String, privKey: PrivateKey): SSLContext {
        val b64 = certPem.replace("\r\n", "\n").lineSequence()
            .filter { !it.startsWith("-----") && it.isNotBlank() }.joinToString("")
        val certDer = KNodeBuffer.from(b64, KNodeBufferEncoding.BASE64).toByteArray()
        val cert = CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate
        val ks = KeyStore.getInstance("PKCS12").apply {
            load(null, charArrayOf())
            setKeyEntry("mock", privKey, charArrayOf(), arrayOf(cert))
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, charArrayOf()) }
        return SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }
    }
}

@JestSuite
val mysqlClientAndPoolLoopbackSuite: JestSuiteNode = jestSuite("MysqlClientAndPoolLoopback") {
    describe("Pure-Kotlin RSA-OAEP-SHA1 verification against JCA") {
        it("encrypts caching_sha2_password XOR scramble compatible with standard OpenSSL/JCA OAEP") {
            runMysqlLoop {
                val kp = KNodeCrypto.generateKeyPair("rsa", KNodeKeyPairOptions(modulusLength = 2048)).await()
                val scramble = ByteArray(20) { (it * 7 + 3).toByte() }
                val cipherBytes = MysqlAuthHandler.encryptPasswordWithRsaPublicKey(
                    password = "MySuperSecretPassword!",
                    scramble = scramble,
                    publicKeyPem = kp.publicKeyPem
                )
                val priv = parsePrivateKeyFromPem(kp.privateKeyPem)
                val jcaCipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-1AndMGF1Padding")
                jcaCipher.init(Cipher.DECRYPT_MODE, priv)
                val xored = jcaCipher.doFinal(cipherBytes)
                val recovered = ByteArray(xored.size) { i ->
                    (xored[i].toInt() xor scramble[i % scramble.size].toInt()).toByte()
                }.decodeToString().trimEnd('\u0000')
                expect(recovered).toBe("MySuperSecretPassword!")
            }
        }
    }

    describe("Live MySQL client handshake, TLS SSLRequest, queries, prepared statements, streaming, and pool queueing") {
        it("completes caching_sha2_password RSA full-auth, text/binary ResultSets, streaming, and transactions") {
            runMysqlLoop { loop ->
                val (certPem, keyPem, pubPem) = generateRsaAndSelfSignedCert("localhost")
                val mockServer = MockMysqlServer(loop, certPem, keyPem, pubPem, expectedPassword = "db-secret")
                val port = mockServer.listen()
                try {
                    val conn = MysqlConnection(
                        options = MysqlConnectOptions(
                            host = "127.0.0.1",
                            port = port,
                            user = "app",
                            password = "db-secret",
                            database = "testdb",
                            security = MysqlSecurityMode.DISABLED,
                            allowPublicKeyRetrieval = true
                        ),
                        eventLoop = loop
                    )
                    conn.connectAwait()
                    expect(conn.isConnected).toBeTruthy()
                    expect(conn.isAuthenticated).toBeTruthy()
                    expect(conn.isTlsActive).toBeFalsy()
                    expect(conn.serverVersion).toBe("8.4.0-knode-mock")

                    conn.pingAwait()

                    val rs = conn.queryAwait("SELECT id, title FROM items WHERE tag = ?", listOf("o'reilly"))
                    expect(rs.size).toBe(2)
                    expect(rs.rows[0].getInt("id")).toBe(101)
                    expect(rs.rows[0].getString("title")).toBe("Alpha")
                    expect(rs.rows[1].getString("title")).toBe("Beta")
                    expect(mockServer.executedQueries.last()).toContain("'o\\'reilly'")

                    val binRs = conn.executeAwait("SELECT id, note FROM items WHERE id = ?", listOf(42))
                    expect(binRs.size).toBe(1)
                    expect(binRs.rows[0].getInt("id")).toBe(42)
                    expect(binRs.rows[0].getString("note")).toBe("Prepared-42")

                    val streamedRows = mutableListOf<String>()
                    val stream = conn.queryStream("SELECT id, title FROM items")
                    stream.onRow { r -> streamedRows.add(r.getString("title")!!) }
                    stream.awaitCompletion()
                    expect(streamedRows).toEqual(listOf("Alpha", "Beta"))

                    // Transaction auto-rollback on error
                    expect.suspending {
                        conn.transaction<Unit> { tx ->
                            tx.queryAwait("INSERT INTO items VALUES (1)")
                            throw IllegalStateException("abort tx")
                        }
                    }.rejects.toThrow("abort tx")
                    expect(mockServer.executedQueries.takeLast(3)).toEqual(
                        listOf("START TRANSACTION", "INSERT INTO items VALUES (1)", "ROLLBACK")
                    )

                    conn.endAwait()
                } finally {
                    mockServer.close()
                }
            }
        }

        it("upgrades plaintext handshake via SSLRequest into TLS and sends caching_sha2_password over encrypted socket") {
            runMysqlLoop { loop ->
                val (certPem, keyPem, pubPem) = generateRsaAndSelfSignedCert("localhost")
                val mockServer = MockMysqlServer(loop, certPem, keyPem, pubPem, expectedPassword = "tls-secret")
                val port = mockServer.listen()
                try {
                    val conn = MysqlConnection(
                        options = MysqlConnectOptions(
                            host = "127.0.0.1",
                            port = port,
                            user = "app",
                            password = "tls-secret",
                            security = MysqlSecurityMode.VERIFY_IDENTITY,
                            tlsOptions = KNodeTlsConnectOptions(
                                ca = listOf(KNodeBuffer.from(certPem)),
                                servername = "localhost",
                                rejectUnauthorized = true
                            )
                        ),
                        eventLoop = loop
                    )
                    conn.connectAwait()
                    expect(conn.isTlsActive).toBeTruthy()
                    val countRs = conn.queryAwait("SELECT COUNT(*) FROM items")
                    expect(countRs.rows[0].getLong(0)).toBe(7L)
                    conn.endAwait()
                } finally {
                    mockServer.close()
                }
            }
        }

        it("bounds active connections in MysqlPool, queues overflow waiters FIFO, and enforces queueLimit") {
            runMysqlLoop { loop ->
                val (certPem, keyPem, pubPem) = generateRsaAndSelfSignedCert("localhost")
                val mockServer = MockMysqlServer(loop, certPem, keyPem, pubPem, expectedPassword = "poolpass")
                val port = mockServer.listen()
                try {
                    val pool = MysqlPool(
                        options = MysqlConnectOptions(
                            host = "127.0.0.1",
                            port = port,
                            user = "app",
                            password = "poolpass",
                            security = MysqlSecurityMode.DISABLED,
                            maxConnections = 2,
                            queueLimit = 2,
                            acquireTimeoutMs = 5000L
                        ),
                        eventLoop = loop
                    )

                    // Acquire 2 active leases -> saturates pool
                    val lease1 = pool.acquireAwait()
                    val lease2 = pool.acquireAwait()
                    expect(pool.activeCount).toBe(2)

                    // Enqueue 2 waiters (within queueLimit=2); 3rd waiter exceeds queueLimit!
                    val queued3 = pool.acquire()
                    val queued4 = pool.acquire()
                    expect(pool.queuedCount).toBe(2)

                    val overflowPromise = pool.acquire()
                    expect(overflowPromise).rejects.toThrow("queue limit")

                    lease1.release()
                    val got3 = queued3.await()
                    expect(got3.queryAwait("SELECT COUNT(*) FROM items").rows[0].getLong(0)).toBe(7L)
                    got3.release()

                    lease2.release()
                    val got4 = queued4.await()
                    got4.release()

                    // Max 2 connections ever opened on the mock server!
                    expect(mockServer.acceptedConnectionIds).toHaveLength(2)
                    expect(pool.idleCount).toBe(2)
                    pool.endAwait()
                } finally {
                    mockServer.close()
                }
            }
        }
    }
}
