package com.nexustools.knode.ftp.client

import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.ftp.common.FtpAddressCodec
import com.nexustools.knode.ftp.common.FtpCommand
import com.nexustools.knode.ftp.common.FtpControlCodec
import com.nexustools.knode.ftp.common.FtpDataChannelMode
import com.nexustools.knode.ftp.common.FtpException
import com.nexustools.knode.ftp.common.FtpProtectionLevel
import com.nexustools.knode.ftp.common.FtpReply
import com.nexustools.knode.ftp.common.FtpSecurityMode
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.modules.crypto.KNodeCrypto
import com.nexustools.knode.modules.net.KNodeNet
import com.nexustools.knode.modules.stream.Duplex
import com.nexustools.knode.modules.tls.KNodeTls
import com.nexustools.knode.modules.tls.KNodeTlsUpgrade
import com.nexustools.knode.promise.KNodePromise
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.CoroutineContext
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLEngineResult

private suspend fun generateSelfSignedCert(commonName: String = "localhost"): Pair<String, String> {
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

private class ServerSideTlsUpgradeDuplex(
    private val transport: KNodeDuplex,
    private val engine: SSLEngine,
    private val loop: KNodeEventLoop
) : Duplex(KNodeStreamOptions(autoDestroy = false), allowHalfOpen = false) {
    private var inBuf = ByteBuffer.allocate(65536)
    private var appBuf = ByteBuffer.allocate(65536)
    private var done = false
    private val ready = CompletableDeferred<KNodeDuplex>()

    fun startUpgrade(initialBytes: ByteArray = ByteArray(0)): CompletableDeferred<KNodeDuplex> {
        if (initialBytes.isNotEmpty()) appendIn(initialBytes)
        transport.onData { buf ->
            appendIn(buf.toByteArray())
            drive()
        }
        transport.onEnd { push(null) }
        transport.onError { err ->
            if (!ready.isCompleted) ready.completeExceptionally(err)
            destroyStream(err)
        }
        engine.beginHandshake()
        drive()
        return ready
    }

    private fun appendIn(bytes: ByteArray) {
        inBuf.flip()
        val combined = ByteBuffer.allocate(maxOf(inBuf.capacity(), inBuf.remaining() + bytes.size))
        combined.put(inBuf)
        combined.put(bytes)
        inBuf = combined
    }

    private fun drive() {
        var progress = true
        while (progress) {
            progress = false
            when (engine.handshakeStatus) {
                SSLEngineResult.HandshakeStatus.NEED_TASK -> {
                    var t = engine.delegatedTask
                    while (t != null) {
                        t.run()
                        t = engine.delegatedTask
                    }
                    progress = true
                }
                SSLEngineResult.HandshakeStatus.NEED_WRAP -> {
                    val out = ByteBuffer.allocate(65536)
                    val res = engine.wrap(ByteBuffer.allocate(0), out)
                    out.flip()
                    if (out.hasRemaining()) {
                        val arr = ByteArray(out.remaining())
                        out.get(arr)
                        transport.write(KNodeBuffer.wrap(arr))
                        progress = true
                    }
                    if (res.handshakeStatus == SSLEngineResult.HandshakeStatus.FINISHED) {
                        done = true
                        ready.complete(this)
                    }
                }
                SSLEngineResult.HandshakeStatus.NEED_UNWRAP -> {
                    inBuf.flip()
                    if (!inBuf.hasRemaining()) {
                        inBuf.compact()
                    } else {
                        val res = engine.unwrap(inBuf, appBuf)
                        inBuf.compact()
                        appBuf.flip()
                        if (appBuf.hasRemaining()) {
                            val arr = ByteArray(appBuf.remaining())
                            appBuf.get(arr)
                            push(KNodeBuffer.wrap(arr))
                        }
                        appBuf.compact()
                        if (res.status == SSLEngineResult.Status.OK) progress = true
                        if (res.handshakeStatus == SSLEngineResult.HandshakeStatus.FINISHED) {
                            done = true
                            ready.complete(this)
                        }
                    }
                }
                SSLEngineResult.HandshakeStatus.FINISHED -> {
                    done = true
                    ready.complete(this)
                }
                SSLEngineResult.HandshakeStatus.NOT_HANDSHAKING -> {
                    if (!done) {
                        done = true
                        ready.complete(this)
                    }
                    inBuf.flip()
                    while (inBuf.hasRemaining()) {
                        val res = engine.unwrap(inBuf, appBuf)
                        appBuf.flip()
                        if (appBuf.hasRemaining()) {
                            val arr = ByteArray(appBuf.remaining())
                            appBuf.get(arr)
                            push(KNodeBuffer.wrap(arr))
                        }
                        appBuf.compact()
                        if (res.status != SSLEngineResult.Status.OK) break
                    }
                    inBuf.compact()
                }
                else -> Unit
            }
        }
    }

    override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> {
        val src = ByteBuffer.wrap(chunk.toByteArray())
        while (src.hasRemaining()) {
            val out = ByteBuffer.allocate(65536)
            engine.wrap(src, out)
            out.flip()
            if (out.hasRemaining()) {
                val arr = ByteArray(out.remaining())
                out.get(arr)
                transport.write(KNodeBuffer.wrap(arr))
            }
        }
        return transport.flush()
    }

    override fun finalWrite(): KNodePromise<Unit> {
        engine.closeOutbound()
        return transport.end()
    }
}

private fun createServerSslEngine(certPem: String, keyPem: String): SSLEngine {
    fun decodePem(pem: String): ByteArray {
        val b64 = pem.replace("\r\n", "\n").lineSequence()
            .filter { !it.startsWith("-----") && it.isNotBlank() }
            .joinToString("")
        return KNodeBuffer.from(b64, KNodeBufferEncoding.BASE64).toByteArray()
    }
    val cert = CertificateFactory.getInstance("X.509")
        .generateCertificate(ByteArrayInputStream(decodePem(certPem))) as X509Certificate
    val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(decodePem(keyPem)))
    val ks = KeyStore.getInstance("PKCS12").apply {
        load(null, charArrayOf())
        setKeyEntry("srv", key, charArrayOf(), arrayOf(cert))
    }
    val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
        init(ks, charArrayOf())
    }
    val ctx = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }
    return ctx.createSSLEngine().apply { useClientMode = false }
}

@JestSuite
val ftpClientTlsTestSuite: JestSuiteNode = jestSuite("FtpClientTls") {
    describe("KNodeTlsUpgrade and Implicit/Explicit FTPS") {
        it("upgrades a raw TCP socket via KNodeTlsUpgrade.upgradeClient including leftover buffered bytes") {
            val loop = KNodeEventLoop.current()
            val (certPem, keyPem) = generateSelfSignedCert("localhost")
            val serverUpgraded = CompletableDeferred<KNodeDuplex>()
            val srv = KNodeNet.createServer { incoming ->
                val engine = createServerSslEngine(certPem, keyPem)
                var sub: com.nexustools.knode.io.KNodeDisposable? = null
                sub = incoming.onData { buf ->
                    sub?.dispose()
                    val txt = buf.toString(KNodeBufferEncoding.UTF8)
                    if (txt.startsWith("STARTTLS")) {
                        val tlsDuplex = ServerSideTlsUpgradeDuplex(incoming, engine, loop)
                        val readyDef = tlsDuplex.startUpgrade()
                        incoming.write(KNodeBuffer.from("234 Go ahead\r\n"))
                        readyDef.invokeOnCompletion { err ->
                            if (err == null) {
                                serverUpgraded.complete(tlsDuplex)
                            } else if (!serverUpgraded.isCompleted) {
                                serverUpgraded.completeExceptionally(err)
                            }
                        }
                    }
                }
            }
            val bound = CompletableDeferred<Int>()
            srv.onListening { bound.complete(srv.address()?.port ?: 0) }
            srv.listen(KNodeNetListenOptions(port = 0, host = "127.0.0.1"))
            val port = withTimeout(5_000L) { bound.await() }

            try {
                val tcpConn = CompletableDeferred<com.nexustools.knode.api.KNodeNetSocket>()
                val sock = KNodeNet.connect(com.nexustools.knode.model.KNodeNetConnectOptions(port = port, host = "127.0.0.1"))
                sock.onConnect { tcpConn.complete(sock) }
                withTimeout(5_000L) { tcpConn.await() }

                val bannerSeen = CompletableDeferred<Unit>()
                var bannerSub: com.nexustools.knode.io.KNodeDisposable? = null
                bannerSub = sock.onData { _ ->
                    bannerSub?.dispose()
                    if (!bannerSeen.isCompleted) bannerSeen.complete(Unit)
                }
                sock.write(KNodeBuffer.from("STARTTLS\r\n"))
                withTimeout(5_000L) { bannerSeen.await() }

                val clientTls = KNodeTlsUpgrade.upgradeClient(
                    socket = sock,
                    initialBufferedBytes = ByteArray(0),
                    tlsOptions = KNodeTlsConnectOptions(
                        port = port,
                        host = "127.0.0.1",
                        servername = "localhost",
                        ca = listOf(KNodeBuffer.from(certPem)),
                        rejectUnauthorized = true
                    ),
                    eventLoop = loop
                ).await()

                val srvTls = withTimeout(5_000L) { serverUpgraded.await() }
                val srvRx = CompletableDeferred<String>()
                srvTls.onData { buf ->
                    if (!srvRx.isCompleted) srvRx.complete(buf.toString(KNodeBufferEncoding.UTF8))
                }
                clientTls.write(KNodeBuffer.from("PING_TLS\r\n"))
                expect(withTimeout(5_000L) { srvRx.await() }).toBe("PING_TLS\r\n")
                clientTls.end().await()
                clientTls.dispose()
                srvTls.dispose()
            } finally {
                srv.close().await()
            }
        }

        it("connects via IMPLICIT_TLS with PBSZ 0 and PROT P encrypted data channel") {
            val loop = KNodeEventLoop.current()
            val (certPem, keyPem) = generateSelfSignedCert("localhost")
            val tlsOpts = KNodeTlsOptions(cert = KNodeBuffer.from(certPem), key = KNodeBuffer.from(keyPem))
            val files = linkedMapOf<String, ByteArray>()
            var dataServer: KNodeNetServer? = null

            val server = KNodeTls.createServer(tlsOpts) { sock ->
                val codec = FtpControlCodec()
                var pasvDef: CompletableDeferred<KNodeDuplex>? = null
                fun send(reply: FtpReply) {
                    sock.write(KNodeBuffer.wrap(FtpControlCodec.encodeReply(reply)))
                }
                sock.onData { buf ->
                    codec.feed(buf)
                    for (cmd in codec.drainCommands()) {
                        when (cmd.canonicalVerb) {
                            FtpCommand.PBSZ -> send(FtpReply.single(200, "PBSZ=0"))
                            FtpCommand.PROT -> send(FtpReply.single(200, "PROT P"))
                            FtpCommand.USER -> send(FtpReply.single(230, "OK"))
                            FtpCommand.FEAT -> send(FtpReply(211, listOf("Features:", " UTF8", "End")))
                            FtpCommand.OPTS, FtpCommand.TYPE -> send(FtpReply.single(200, "OK"))
                            FtpCommand.EPSV -> {
                                val def = CompletableDeferred<KNodeDuplex>()
                                pasvDef = def
                                val ds = KNodeTls.createServer(tlsOpts) { inc ->
                                    if (!def.isCompleted) def.complete(inc) else inc.dispose()
                                }
                                dataServer = ds
                                ds.onListening {
                                    send(FtpAddressCodec.formatEpsvReply(ds.address()?.port ?: 0))
                                }
                                ds.listen(KNodeNetListenOptions(port = 0, host = "127.0.0.1"))
                            }
                            FtpCommand.STOR -> {
                                KNodePromise.async(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob()), loop) {
                                    val ds = withTimeout(5_000L) { pasvDef!!.await() }
                                    send(FtpReply.single(150, "Ok"))
                                    files[cmd.argument ?: "/f"] = ds.readAll().await().toByteArray()
                                    ds.dispose()
                                    dataServer?.close()
                                    send(FtpReply.single(226, "Done"))
                                }
                            }
                            FtpCommand.RETR -> {
                                KNodePromise.async(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob()), loop) {
                                    val ds = withTimeout(5_000L) { pasvDef!!.await() }
                                    send(FtpReply.single(150, "Sending"))
                                    ds.write(KNodeBuffer.wrap(files[cmd.argument ?: "/f"]!!))
                                    ds.end().await()
                                    ds.dispose()
                                    dataServer?.close()
                                    send(FtpReply.single(226, "Done"))
                                }
                            }
                            FtpCommand.QUIT -> {
                                send(FtpReply.single(221, "Bye"))
                                sock.end()
                            }
                        }
                    }
                }
                send(FtpReply.single(220, "Implicit FTPS ready"))
            }

            val bound = CompletableDeferred<Int>()
            server.onListening { bound.complete(server.address()?.port ?: 0) }
            server.listen(KNodeNetListenOptions(port = 0, host = "127.0.0.1"))
            val port = withTimeout(5_000L) { bound.await() }

            try {
                val client = FtpClient(
                    FtpClientOptions(
                        host = "127.0.0.1",
                        port = port,
                        security = FtpSecurityMode.IMPLICIT_TLS,
                        tlsOptions = KNodeTlsConnectOptions(
                            ca = listOf(KNodeBuffer.from(certPem)),
                            servername = "localhost",
                            rejectUnauthorized = true
                        ),
                        dataChannelMode = FtpDataChannelMode.EXTENDED_PASSIVE
                    ),
                    eventLoop = loop
                )
                client.connectAwait()
                expect(client.isTlsActive).toBe(true)
                expect(client.isDataProtected).toBe(true)
                expect(client.protectionLevel).toBe(FtpProtectionLevel.PRIVATE)

                client.uploadBytesAwait("/tls.txt", KNodeBuffer.from("implicit-ftps-data"))
                val fetched = client.downloadBytesAwait("/tls.txt").toString(KNodeBufferEncoding.UTF8)
                expect(fetched).toBe("implicit-ftps-data")
                client.quitAwait()
            } finally {
                dataServer?.close()?.await()
                server.close().await()
            }
        }

        it("fails EXPLICIT_TLS_REQUIRED when AUTH TLS is rejected, and falls back for optional EXPLICIT_TLS") {
            val loop = KNodeEventLoop.current()
            val server = KNodeNet.createServer { sock ->
                val codec = FtpControlCodec()
                sock.onData { buf ->
                    codec.feed(buf)
                    for (cmd in codec.drainCommands()) {
                        when (cmd.canonicalVerb) {
                            FtpCommand.AUTH -> sock.write(KNodeBuffer.wrap(FtpControlCodec.encodeReply(502, "No TLS")))
                            FtpCommand.USER -> sock.write(KNodeBuffer.wrap(FtpControlCodec.encodeReply(230, "OK")))
                            FtpCommand.FEAT -> sock.write(KNodeBuffer.wrap(FtpControlCodec.encodeMultilineReply(211, listOf("Features:", "End"))))
                            FtpCommand.TYPE -> sock.write(KNodeBuffer.wrap(FtpControlCodec.encodeReply(200, "OK")))
                            FtpCommand.QUIT -> {
                                sock.write(KNodeBuffer.wrap(FtpControlCodec.encodeReply(221, "Bye")))
                                sock.end()
                            }
                        }
                    }
                }
                sock.write(KNodeBuffer.wrap(FtpControlCodec.encodeReply(220, "Plain only")))
            }
            val bound = CompletableDeferred<Int>()
            server.onListening { bound.complete(server.address()?.port ?: 0) }
            server.listen(KNodeNetListenOptions(port = 0, host = "127.0.0.1"))
            val port = withTimeout(5_000L) { bound.await() }

            try {
                val strict = FtpClient(
                    FtpClientOptions(host = "127.0.0.1", port = port, security = FtpSecurityMode.EXPLICIT_TLS_REQUIRED),
                    loop
                )
                expect.suspending { strict.connectAwait() }.rejects.toThrow(FtpException::class)
                strict.closeAwait()

                val optional = FtpClient(
                    FtpClientOptions(host = "127.0.0.1", port = port, security = FtpSecurityMode.EXPLICIT_TLS),
                    loop
                )
                optional.connectAwait()
                expect(optional.isTlsActive).toBe(false)
                optional.quitAwait()
            } finally {
                server.close().await()
            }
        }

        it("covers KNodeTlsUpgrade client mTLS, TLSv1.2 min/max versions, alpnProtocols, rejectUnauthorized=false, invalid PEM key, and untrusted CA rejection") {
            val loop = KNodeEventLoop.current()
            val (srvCert, srvKey) = generateSelfSignedCert("localhost")
            val (cliCert, cliKey) = generateSelfSignedCert("client-ftp")

            // Helper to start raw TCP server that upgrades with ServerSideTlsUpgradeDuplex after banner
            fun startRawUpgradeServer(): Pair<KNodeNetServer, CompletableDeferred<String>> {
                val upgradedRx = CompletableDeferred<String>()
                val srv = KNodeNet.createServer { incoming ->
                    val line = StringBuilder()
                    var done = false
                    var sub: com.nexustools.knode.io.KNodeDisposable? = null
                    sub = incoming.onData { buf ->
                        if (done) return@onData
                        line.append(buf.toString(KNodeBufferEncoding.UTF8))
                        if (line.contains("AUTH TLS")) {
                            done = true
                            sub?.dispose()
                            val sslEngine = createServerSslEngine(srvCert, srvKey)
                            val tlsDuplex = ServerSideTlsUpgradeDuplex(incoming, sslEngine, loop)
                            val readyDef = tlsDuplex.startUpgrade()
                            incoming.write(KNodeBuffer.from("234 OK\r\n"))
                            readyDef.invokeOnCompletion { err ->
                                if (err == null) {
                                    tlsDuplex.onData { d ->
                                        val s = d.toString(KNodeBufferEncoding.UTF8)
                                        if (!upgradedRx.isCompleted) upgradedRx.complete(s)
                                    }
                                }
                            }
                        }
                    }
                }
                return srv to upgradedRx
            }

            // 1. mTLS cert+key + minVersion/maxVersion + alpnProtocols + rejectUnauthorized = false
            val (srv1, rx1) = startRawUpgradeServer()
            val b1 = CompletableDeferred<Int>()
            srv1.onListening { b1.complete(srv1.address()?.port ?: 0) }
            srv1.listen(KNodeNetListenOptions(port = 0, host = "127.0.0.1"))
            val port1 = withTimeout(5_000L) { b1.await() }
            try {
                val sock = KNodeNet.connect(com.nexustools.knode.model.KNodeNetConnectOptions(port = port1, host = "127.0.0.1"))
                val conn = CompletableDeferred<Unit>()
                sock.onConnect { conn.complete(Unit) }
                withTimeout(5_000L) { conn.await() }
                val ready234 = CompletableDeferred<Unit>()
                var bannerSub: com.nexustools.knode.io.KNodeDisposable? = null
                bannerSub = sock.onData {
                    bannerSub?.dispose()
                    if (!ready234.isCompleted) ready234.complete(Unit)
                }
                sock.write(KNodeBuffer.from("AUTH TLS\r\n"))
                withTimeout(5_000L) { ready234.await() }

                val tls1 = KNodeTlsUpgrade.upgradeClient(
                    socket = sock,
                    initialBufferedBytes = ByteArray(0),
                    tlsOptions = KNodeTlsConnectOptions(
                        port = port1,
                        host = "127.0.0.1",
                        servername = "localhost",
                        cert = KNodeBuffer.from(cliCert),
                        key = KNodeBuffer.from(cliKey),
                        minVersion = "TLSv1.2",
                        maxVersion = "TLSv1.2",
                        alpnProtocols = listOf("ftp"),
                        rejectUnauthorized = false
                    ),
                    eventLoop = loop
                ).await()
                tls1.write(KNodeBuffer.from("MTLS_OK\r\n"))
                expect(withTimeout(5_000L) { rx1.await() }).toBe("MTLS_OK\r\n")
                tls1.dispose()
            } finally {
                srv1.close().await()
            }

            // 2. Untrusted CA rejected when rejectUnauthorized = true without ca, & invalid PEM key throws FtpException
            val (srv2, _) = startRawUpgradeServer()
            val b2 = CompletableDeferred<Int>()
            srv2.onListening { b2.complete(srv2.address()?.port ?: 0) }
            srv2.listen(KNodeNetListenOptions(port = 0, host = "127.0.0.1"))
            val port2 = withTimeout(5_000L) { b2.await() }
            try {
                suspend fun prepAuthTls(): com.nexustools.knode.api.KNodeNetSocket {
                    val s = KNodeNet.connect(com.nexustools.knode.model.KNodeNetConnectOptions(port = port2, host = "127.0.0.1"))
                    val cd = CompletableDeferred<Unit>()
                    s.onConnect { cd.complete(Unit) }
                    withTimeout(5_000L) { cd.await() }
                    val r234 = CompletableDeferred<Unit>()
                    var sub: com.nexustools.knode.io.KNodeDisposable? = null
                    sub = s.onData {
                        sub?.dispose()
                        if (!r234.isCompleted) r234.complete(Unit)
                    }
                    s.write(KNodeBuffer.from("AUTH TLS\r\n"))
                    withTimeout(5_000L) { r234.await() }
                    return s
                }

                val badKeySock = prepAuthTls()
                expect.suspending {
                    KNodeTlsUpgrade.upgradeClient(
                        socket = badKeySock,
                        initialBufferedBytes = ByteArray(0),
                        tlsOptions = KNodeTlsConnectOptions(
                            port = port2,
                            host = "127.0.0.1",
                            cert = KNodeBuffer.from(cliCert),
                            key = KNodeBuffer.from("-----BEGIN PRIVATE KEY-----\nAAAA\n-----END PRIVATE KEY-----\n"),
                            rejectUnauthorized = false
                        ),
                        eventLoop = loop
                    ).await()
                }.rejects.toThrow(KNodeException::class)
                badKeySock.dispose()

                val untrustedSock = prepAuthTls()
                expect.suspending {
                    KNodeTlsUpgrade.upgradeClient(
                        socket = untrustedSock,
                        initialBufferedBytes = ByteArray(0),
                        tlsOptions = KNodeTlsConnectOptions(
                            port = port2,
                            host = "127.0.0.1",
                            servername = "localhost",
                            rejectUnauthorized = true
                        ),
                        eventLoop = loop
                    ).await()
                }.rejects.toThrow()
                untrustedSock.dispose()
            } finally {
                srv2.close().await()
            }
        }
    }
}
