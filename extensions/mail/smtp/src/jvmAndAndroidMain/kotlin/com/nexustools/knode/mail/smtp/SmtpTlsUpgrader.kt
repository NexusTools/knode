package com.nexustools.knode.mail.smtp

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.modules.stream.Duplex
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.promise.KNodePromiseResolvers
import com.nexustools.knode.runtime.KNodePlatformLock
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.InvalidKeySpecException
import java.security.spec.PKCS8EncodedKeySpec
import javax.net.ssl.KeyManager
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLEngineResult
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

internal actual object SmtpTlsUpgrader {
    actual fun upgradeClient(
        socket: KNodeDuplex,
        initialBufferedBytes: ByteArray,
        tlsOptions: KNodeTlsConnectOptions,
        eventLoop: KNodeEventLoop
    ): KNodePromise<KNodeDuplex> {
        val sslContext = buildClientContext(tlsOptions)
        val peerHost = tlsOptions.servername ?: tlsOptions.host
        val engine = sslContext.createSSLEngine(peerHost, tlsOptions.port)
        engine.useClientMode = true
        val params = engine.sslParameters
        if (peerHost.isNotEmpty() && !isNumericIp(peerHost)) {
            params.serverNames = listOf(SNIHostName(peerHost))
            if (tlsOptions.rejectUnauthorized) {
                params.endpointIdentificationAlgorithm = "HTTPS"
            }
        }
        applyVersionBounds(params, tlsOptions.minVersion, tlsOptions.maxVersion)
        engine.sslParameters = params
        return EngineTlsDuplex(socket, engine, eventLoop).startHandshake(initialBufferedBytes)
    }

    actual fun upgradeServer(
        socket: KNodeDuplex,
        initialBufferedBytes: ByteArray,
        tlsOptions: KNodeTlsOptions,
        eventLoop: KNodeEventLoop
    ): KNodePromise<KNodeDuplex> {
        val sslContext = buildServerContext(tlsOptions)
        val engine = sslContext.createSSLEngine()
        engine.useClientMode = false
        if (tlsOptions.requestCert) {
            if (tlsOptions.rejectUnauthorized) engine.needClientAuth = true else engine.wantClientAuth = true
        }
        val params = engine.sslParameters
        applyVersionBounds(params, tlsOptions.minVersion, tlsOptions.maxVersion)
        engine.sslParameters = params
        return EngineTlsDuplex(socket, engine, eventLoop).startHandshake(initialBufferedBytes)
    }

    private fun buildClientContext(options: KNodeTlsConnectOptions): SSLContext {
        val km = buildKeyManagers(options.cert, options.key, null, null, required = false)
        val trustDelegate = buildTrustManager(options.ca)
        val tm: Array<TrustManager> = if (!options.rejectUnauthorized) {
            arrayOf(object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = trustDelegate.acceptedIssuers
            })
        } else {
            arrayOf(trustDelegate)
        }
        return SSLContext.getInstance("TLS").apply { init(km, tm, null) }
    }

    private fun buildServerContext(options: KNodeTlsOptions): SSLContext {
        val km = buildKeyManagers(options.cert, options.key, options.pfx, options.passphrase, required = true)
        val tm: Array<TrustManager> = arrayOf(buildTrustManager(options.ca))
        return SSLContext.getInstance("TLS").apply { init(km, tm, null) }
    }

    private fun buildKeyManagers(
        certBuf: KNodeBuffer?,
        keyBuf: KNodeBuffer?,
        pfxBuf: KNodeBuffer?,
        passphrase: String?,
        required: Boolean
    ): Array<KeyManager>? {
        val passChars = (passphrase ?: "").toCharArray()
        if (pfxBuf != null) {
            val ks = KeyStore.getInstance("PKCS12").apply {
                load(ByteArrayInputStream(pfxBuf.toByteArray()), passChars)
            }
            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            kmf.init(ks, passChars)
            return kmf.keyManagers
        }
        if (certBuf == null || keyBuf == null) {
            if (required) throw KNodeException("TLS server requires cert+key or pfx", code = "ERR_TLS_INVALID_CERT")
            return null
        }
        val cf = CertificateFactory.getInstance("X.509")
        val certs = extractPemBlocks(certBuf.toString(KNodeBufferEncoding.UTF8), "CERTIFICATE")
            .map { der -> cf.generateCertificate(ByteArrayInputStream(der)) as X509Certificate }
            .toTypedArray()
        val (label, keyDer) = extractFirstPem(keyBuf.toString(KNodeBufferEncoding.UTF8))
            ?: throw KNodeException("Invalid private key PEM", code = "ERR_TLS_INVALID_KEY")
        val privateKey = parsePrivateKey(label, keyDer)
        val ks = KeyStore.getInstance("PKCS12").apply {
            load(null, passChars)
            setKeyEntry("knode-key", privateKey, passChars, certs)
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(ks, passChars)
        return kmf.keyManagers
    }

    private fun parsePrivateKey(label: String, der: ByteArray): PrivateKey {
        val pkcs8Der = if (label == "RSA PRIVATE KEY") wrapPkcs1ToPkcs8(der) else der
        val spec = PKCS8EncodedKeySpec(pkcs8Der)
        for (alg in listOf("RSA", "EC", "Ed25519")) {
            try {
                return KeyFactory.getInstance(alg).generatePrivate(spec)
            } catch (_: InvalidKeySpecException) {
            } catch (_: java.security.NoSuchAlgorithmException) {
            }
        }
        throw KNodeException("Unsupported private key PEM format '$label'", code = "ERR_TLS_INVALID_KEY")
    }

    private fun wrapPkcs1ToPkcs8(pkcs1: ByteArray): ByteArray {
        val rsaOid = byteArrayOf(0x30, 0x0D, 0x06, 0x09, 0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x01, 0x05, 0x00)
        val ver = byteArrayOf(0x02, 0x01, 0x00)
        val oct = tlv(0x04, pkcs1)
        return tlv(0x30, ver + rsaOid + oct)
    }

    private fun tlv(tag: Int, value: ByteArray): ByteArray {
        val len = value.size
        val lenBytes = when {
            len < 0x80 -> byteArrayOf(len.toByte())
            len <= 0xFF -> byteArrayOf(0x81.toByte(), len.toByte())
            len <= 0xFFFF -> byteArrayOf(0x82.toByte(), (len ushr 8).toByte(), len.toByte())
            else -> byteArrayOf(0x83.toByte(), (len ushr 16).toByte(), (len ushr 8).toByte(), len.toByte())
        }
        val out = ByteArray(1 + lenBytes.size + len)
        out[0] = tag.toByte()
        lenBytes.copyInto(out, 1)
        value.copyInto(out, 1 + lenBytes.size)
        return out
    }

    private fun buildTrustManager(caBuffers: List<KNodeBuffer>): X509TrustManager {
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        if (caBuffers.isNotEmpty()) {
            val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
            val cf = CertificateFactory.getInstance("X.509")
            var idx = 0
            for (caBuf in caBuffers) {
                for (der in extractPemBlocks(caBuf.toString(KNodeBufferEncoding.UTF8), "CERTIFICATE")) {
                    val cert = cf.generateCertificate(ByteArrayInputStream(der))
                    ks.setCertificateEntry("ca-${idx++}", cert)
                }
            }
            tmf.init(ks)
        } else {
            tmf.init(null as KeyStore?)
        }
        return tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
    }

    private fun extractPemBlocks(pem: String, expectedLabel: String): List<ByteArray> {
        val blocks = mutableListOf<ByteArray>()
        var inside = false
        val b64 = StringBuilder()
        for (raw in pem.replace("\r\n", "\n").lineSequence()) {
            val line = raw.trim()
            if (line == "-----BEGIN $expectedLabel-----") {
                inside = true
                b64.clear()
            } else if (line == "-----END $expectedLabel-----" && inside) {
                inside = false
                blocks.add(KNodeBuffer.from(b64.toString(), KNodeBufferEncoding.BASE64).toByteArray())
            } else if (inside && line.isNotEmpty()) {
                b64.append(line)
            }
        }
        return blocks
    }

    private fun extractFirstPem(pem: String): Pair<String, ByteArray>? {
        var label: String? = null
        val b64 = StringBuilder()
        for (raw in pem.replace("\r\n", "\n").lineSequence()) {
            val line = raw.trim()
            if (line.startsWith("-----BEGIN ") && line.endsWith("-----")) {
                label = line.substring(11, line.length - 5).trim()
                b64.clear()
            } else if (line.startsWith("-----END ") && label != null) {
                return label to KNodeBuffer.from(b64.toString(), KNodeBufferEncoding.BASE64).toByteArray()
            } else if (label != null && line.isNotEmpty()) {
                b64.append(line)
            }
        }
        return null
    }

    private fun applyVersionBounds(params: javax.net.ssl.SSLParameters, minV: String?, maxV: String?) {
        if (minV == null && maxV == null) return
        val order = listOf("TLSv1", "TLSv1.1", "TLSv1.2", "TLSv1.3")
        val minIdx = minV?.let { order.indexOf(it) }?.takeIf { it >= 0 } ?: 2
        val maxIdx = maxV?.let { order.indexOf(it) }?.takeIf { it >= 0 } ?: 3
        if (minIdx <= maxIdx) params.protocols = order.subList(minIdx, maxIdx + 1).toTypedArray()
    }

    private fun isNumericIp(host: String): Boolean =
        host.all { it.isDigit() || it == '.' || it == ':' } && ('.' in host || ':' in host)

    private class EngineTlsDuplex(
        private val transport: KNodeDuplex,
        private val engine: SSLEngine,
        private val eventLoop: KNodeEventLoop
    ) : Duplex(KNodeStreamOptions(autoDestroy = false), allowHalfOpen = false) {
        private val stateLock = KNodePlatformLock()
        private var netInBuf: ByteBuffer = ByteBuffer.allocate(engine.session.packetBufferSize.coerceAtLeast(32768))
        private var appOutBuf: ByteBuffer = ByteBuffer.allocate(engine.session.applicationBufferSize.coerceAtLeast(32768))
        private var handshakeCompleted = false
        private var handshakePromise: KNodePromiseResolvers<KNodeDuplex>? = null
        private val disposables = mutableListOf<KNodeDisposable>()

        fun startHandshake(initialBytes: ByteArray): KNodePromise<KNodeDuplex> {
            val resolvers = KNodePromise.withResolvers<KNodeDuplex>(eventLoop)
            handshakePromise = resolvers
            if (initialBytes.isNotEmpty()) appendNetIn(initialBytes)
            disposables.add(transport.onData { buf -> onTransportData(buf.toByteArray()) })
            disposables.add(transport.onError { err -> failUpgradeOrStream(err) })
            disposables.add(transport.onEnd {
                if (!handshakeCompleted) failUpgradeOrStream(KNodeException("TLS handshake closed unexpectedly", code = "ECONNRESET"))
                else push(null)
            })
            disposables.add(transport.onClose {
                if (!handshakeCompleted) failUpgradeOrStream(KNodeException("TLS transport closed during handshake", code = "ECONNRESET"))
                else dispose()
            })
            try {
                engine.beginHandshake()
                driveEngine()
            } catch (t: Throwable) {
                failUpgradeOrStream(t)
            }
            return resolvers.promise
        }

        override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> {
            val raw = chunk.toByteArray()
            if (raw.isEmpty()) return KNodePromise.resolve(Unit, eventLoop)
            return try {
                val src = ByteBuffer.wrap(raw)
                val outList = mutableListOf<ByteArray>()
                stateLock.withLock {
                    while (src.hasRemaining()) {
                        var pktBuf = ByteBuffer.allocate(engine.session.packetBufferSize.coerceAtLeast(16384))
                        val res = engine.wrap(src, pktBuf)
                        when (res.status) {
                            SSLEngineResult.Status.OK -> {
                                pktBuf.flip()
                                if (pktBuf.hasRemaining()) {
                                    val arr = ByteArray(pktBuf.remaining())
                                    pktBuf.get(arr)
                                    outList.add(arr)
                                }
                            }
                            SSLEngineResult.Status.BUFFER_OVERFLOW -> {
                                pktBuf = ByteBuffer.allocate(engine.session.packetBufferSize * 2)
                                val retry = engine.wrap(src, pktBuf)
                                pktBuf.flip()
                                if (pktBuf.hasRemaining()) {
                                    val arr = ByteArray(pktBuf.remaining())
                                    pktBuf.get(arr)
                                    outList.add(arr)
                                }
                                if (retry.status == SSLEngineResult.Status.CLOSED) break
                            }
                            SSLEngineResult.Status.CLOSED -> break
                            else -> break
                        }
                    }
                }
                for (arr in outList) transport.write(KNodeBuffer.wrap(arr))
                transport.flush()
            } catch (t: Throwable) {
                KNodePromise.reject(t, eventLoop)
            }
        }

        override fun finalWrite(): KNodePromise<Unit> {
            try {
                stateLock.withLock { engine.closeOutbound() }
                val outChunks = mutableListOf<ByteArray>()
                stateLock.withLock {
                    while (!engine.isOutboundDone) {
                        val outBuf = ByteBuffer.allocate(engine.session.packetBufferSize.coerceAtLeast(16384))
                        val res = engine.wrap(EMPTY_BUF, outBuf)
                        outBuf.flip()
                        if (outBuf.hasRemaining()) {
                            val arr = ByteArray(outBuf.remaining())
                            outBuf.get(arr)
                            outChunks.add(arr)
                        } else if (res.status == SSLEngineResult.Status.CLOSED || res.bytesProduced() == 0) {
                            break
                        }
                    }
                }
                for (chunk in outChunks) transport.write(KNodeBuffer.wrap(chunk))
            } catch (_: Throwable) {
            }
            return transport.end()
        }

        override fun dispose() {
            for (d in disposables) d.dispose()
            disposables.clear()
            super.dispose()
            transport.dispose()
        }

        private fun onTransportData(bytes: ByteArray) {
            if (bytes.isEmpty()) return
            appendNetIn(bytes)
            try {
                driveEngine()
            } catch (t: Throwable) {
                failUpgradeOrStream(t)
            }
        }

        private fun appendNetIn(bytes: ByteArray) {
            stateLock.withLock {
                netInBuf.flip()
                val rem = netInBuf.remaining()
                val needed = rem + bytes.size
                val target = if (needed > netInBuf.capacity()) {
                    ByteBuffer.allocate(maxOf(netInBuf.capacity() * 2, needed))
                } else {
                    ByteBuffer.allocate(netInBuf.capacity())
                }
                target.put(netInBuf)
                target.put(bytes)
                netInBuf = target
            }
        }

        private fun driveEngine() {
            val plaintextChunks = mutableListOf<ByteArray>()
            val pendingOutbound = mutableListOf<ByteArray>()
            var resolvedNow = false

            stateLock.withLock {
                var progress = true
                while (progress) {
                    progress = false
                    when (engine.handshakeStatus) {
                        SSLEngineResult.HandshakeStatus.NEED_TASK -> {
                            var task = engine.delegatedTask
                            while (task != null) {
                                task.run()
                                task = engine.delegatedTask
                            }
                            progress = true
                        }
                        SSLEngineResult.HandshakeStatus.NEED_WRAP -> {
                            val outBuf = ByteBuffer.allocate(engine.session.packetBufferSize.coerceAtLeast(32768))
                            val res = engine.wrap(EMPTY_BUF, outBuf)
                            outBuf.flip()
                            if (outBuf.hasRemaining()) {
                                val arr = ByteArray(outBuf.remaining())
                                outBuf.get(arr)
                                pendingOutbound.add(arr)
                            }
                            if (res.handshakeStatus != SSLEngineResult.HandshakeStatus.NEED_WRAP || outBuf.position() > 0) {
                                progress = true
                            }
                            if (res.handshakeStatus == SSLEngineResult.HandshakeStatus.FINISHED) {
                                handshakeCompleted = true
                                resolvedNow = true
                            }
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
                                    val arr = ByteArray(appOutBuf.remaining())
                                    appOutBuf.get(arr)
                                    plaintextChunks.add(arr)
                                }
                                appOutBuf.compact()
                                when (res.status) {
                                    SSLEngineResult.Status.OK -> progress = true
                                    SSLEngineResult.Status.BUFFER_OVERFLOW -> {
                                        appOutBuf = ByteBuffer.allocate(appOutBuf.capacity() * 2)
                                        progress = true
                                    }
                                    SSLEngineResult.Status.BUFFER_UNDERFLOW -> {
                                        if (netInBuf.capacity() < engine.session.packetBufferSize) {
                                            netInBuf.flip()
                                            val bigger = ByteBuffer.allocate(engine.session.packetBufferSize * 2)
                                            bigger.put(netInBuf)
                                            netInBuf = bigger
                                        }
                                        progress = false
                                    }
                                    SSLEngineResult.Status.CLOSED -> progress = false
                                }
                                if (res.handshakeStatus == SSLEngineResult.HandshakeStatus.FINISHED) {
                                    handshakeCompleted = true
                                    resolvedNow = true
                                }
                            }
                        }
                        SSLEngineResult.HandshakeStatus.FINISHED -> {
                            handshakeCompleted = true
                            resolvedNow = true
                        }
                        SSLEngineResult.HandshakeStatus.NOT_HANDSHAKING -> {
                            if (!handshakeCompleted) {
                                handshakeCompleted = true
                                resolvedNow = true
                            }
                            netInBuf.flip()
                            while (netInBuf.hasRemaining()) {
                                val res = engine.unwrap(netInBuf, appOutBuf)
                                appOutBuf.flip()
                                if (appOutBuf.hasRemaining()) {
                                    val arr = ByteArray(appOutBuf.remaining())
                                    appOutBuf.get(arr)
                                    plaintextChunks.add(arr)
                                }
                                appOutBuf.compact()
                                if (res.status == SSLEngineResult.Status.BUFFER_OVERFLOW) {
                                    appOutBuf = ByteBuffer.allocate(appOutBuf.capacity() * 2)
                                    continue
                                }
                                if (res.status == SSLEngineResult.Status.BUFFER_UNDERFLOW || res.status == SSLEngineResult.Status.CLOSED) {
                                    break
                                }
                            }
                            netInBuf.compact()
                        }
                        else -> Unit
                    }
                }
            }

            for (out in pendingOutbound) transport.write(KNodeBuffer.wrap(out))
            if (resolvedNow) {
                val res = handshakePromise
                handshakePromise = null
                res?.resolve(this)
            }
            for (plain in plaintextChunks) push(KNodeBuffer.wrap(plain))
        }

        private fun failUpgradeOrStream(err: Throwable) {
            val res = handshakePromise
            handshakePromise = null
            if (res != null && !handshakeCompleted) res.reject(err)
            else destroyStream(err)
        }

        companion object {
            private val EMPTY_BUF: ByteBuffer = ByteBuffer.allocate(0)
        }
    }
}
