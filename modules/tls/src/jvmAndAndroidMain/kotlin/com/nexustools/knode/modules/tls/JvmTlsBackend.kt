package com.nexustools.knode.modules.tls

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.model.KNodeTlsPeerCertificate
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketException
import java.security.KeyFactory
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.InvalidKeySpecException
import java.security.spec.PKCS8EncodedKeySpec
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.KeyManager
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

internal class JvmTlsBackend : TlsPlatformBackend {
    override fun connectTls(options: KNodeTlsConnectOptions): TlsTransportConnection {
        val tlsOpts = KNodeTlsOptions(
            key = options.key,
            cert = options.cert,
            ca = options.ca,
            alpnProtocols = options.alpnProtocols,
            minVersion = options.minVersion,
            maxVersion = options.maxVersion,
            rejectUnauthorized = options.rejectUnauthorized
        )
        val authErrorRef = AtomicReference<String?>(null)
        val ctx = buildSslContext(tlsOpts, isServer = false, authErrorRef = authErrorRef)
        val rawSocket = ctx.socketFactory.createSocket() as SSLSocket
        try {
            val resolvedHost = InetAddress.getByName(options.host)
            val target = InetSocketAddress(resolvedHost, options.port)
            val params = rawSocket.sslParameters
            val sni = options.servername
            if (!sni.isNullOrEmpty() && resolvedHost.hostAddress != sni && !isNumericIp(sni)) {
                params.serverNames = listOf(SNIHostName(sni))
            }
            if (options.rejectUnauthorized) {
                params.endpointIdentificationAlgorithm = "HTTPS"
            }
            applyVersionBounds(params, options.minVersion, options.maxVersion)
            applyAlpnProtocols(params, options.alpnProtocols)
            rawSocket.sslParameters = params
            val timeout = options.timeoutMs.toInt().coerceAtLeast(0)
            rawSocket.connect(target, timeout)
            if (timeout > 0) rawSocket.soTimeout = timeout
            rawSocket.startHandshake()
            if (timeout > 0) rawSocket.soTimeout = 0
        } catch (err: IOException) {
            rawSocket.close()
            throw mapTlsIoException("connect", err)
        } catch (err: Throwable) {
            rawSocket.close()
            throw err
        }
        return JvmSslConnection(
            socket = rawSocket,
            authorized = authErrorRef.get() == null,
            authorizationError = authErrorRef.get()
        )
    }

    override fun listenTls(
        tlsOptions: KNodeTlsOptions,
        host: String,
        port: Int,
        backlog: Int,
        exclusive: Boolean,
        ipv6Only: Boolean
    ): TlsTransportListener {
        val ctx = buildSslContext(tlsOptions, isServer = true, authErrorRef = null)
        val server = ctx.serverSocketFactory.createServerSocket() as SSLServerSocket
        try {
            server.reuseAddress = !exclusive
            server.needClientAuth = tlsOptions.requestCert && tlsOptions.rejectUnauthorized
            server.wantClientAuth = tlsOptions.requestCert && !tlsOptions.rejectUnauthorized
            val params = server.sslParameters
            applyVersionBounds(params, tlsOptions.minVersion, tlsOptions.maxVersion)
            applyAlpnProtocols(params, tlsOptions.alpnProtocols)
            server.sslParameters = params
            server.bind(InetSocketAddress(InetAddress.getByName(host), port), backlog.coerceAtLeast(1))
        } catch (err: IOException) {
            server.close()
            throw mapTlsIoException("listen", err)
        }
        return JvmSslListener(server, tlsOptions)
    }

    override fun getCiphers(): List<String> =
        SSLContext.getDefault().defaultSSLParameters.cipherSuites.toList()

    private fun buildSslContext(
        options: KNodeTlsOptions,
        isServer: Boolean,
        authErrorRef: AtomicReference<String?>?
    ): SSLContext {
        val km: Array<KeyManager>? = buildKeyManagers(options, isServer)
        val trustDelegate = buildBaseTrustManager(options)
        val tm: Array<TrustManager> = if (authErrorRef != null) {
            arrayOf(object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
                    trustDelegate.checkClientTrusted(chain, authType)
                }

                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                    try {
                        trustDelegate.checkServerTrusted(chain, authType)
                    } catch (err: CertificateException) {
                        authErrorRef.set(err.message ?: "CERT_UNTRUSTED")
                        if (options.rejectUnauthorized) throw err
                    }
                }

                override fun getAcceptedIssuers(): Array<X509Certificate> = trustDelegate.acceptedIssuers
            })
        } else {
            arrayOf(trustDelegate)
        }
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(km, tm, null)
        return ctx
    }

    private fun buildKeyManagers(options: KNodeTlsOptions, isServer: Boolean): Array<KeyManager>? {
        val passChars = (options.passphrase ?: "").toCharArray()
        val pfxBuf = options.pfx
        if (pfxBuf != null) {
            val ks = KeyStore.getInstance("PKCS12")
            ks.load(ByteArrayInputStream(pfxBuf.toByteArray()), passChars)
            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            kmf.init(ks, passChars)
            return kmf.keyManagers
        }
        val certBuf = options.cert
        val keyBuf = options.key
        if (certBuf == null || keyBuf == null) {
            if (isServer) {
                throw KNodeException("TLS server requires cert+key or pfx", code = "ERR_TLS_CERT_ALTNAME_FORMAT")
            }
            return null
        }
        val cf = CertificateFactory.getInstance("X.509")
        val certChain = PemCertParser.extractPemBlocks(certBuf.toByteArray(), "CERTIFICATE")
            .map { der -> cf.generateCertificate(ByteArrayInputStream(der)) as X509Certificate }
            .toTypedArray()
        if (certChain.isEmpty()) {
            throw KNodeException("No X.509 certificate found in TLS cert PEM", code = "ERR_TLS_INVALID_CERT")
        }
        val (kind, keyDer) = PemCertParser.extractPrivateKeyDer(keyBuf.toByteArray())
            ?: throw KNodeException("Unable to decode private key PEM", code = "ERR_TLS_INVALID_KEY")
        val privateKey = parsePrivateKey(kind, keyDer)
        val ks = KeyStore.getInstance("PKCS12")
        ks.load(null, passChars)
        ks.setKeyEntry("knode-key", privateKey, passChars, certChain)
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(ks, passChars)
        return kmf.keyManagers
    }

    private fun parsePrivateKey(kind: String, der: ByteArray): PrivateKey {
        if (kind == "PKCS8") {
            val spec = PKCS8EncodedKeySpec(der)
            for (alg in listOf("RSA", "EC", "Ed25519")) {
                try {
                    return KeyFactory.getInstance(alg).generatePrivate(spec)
                } catch (_: InvalidKeySpecException) {
                    // Try next algorithm
                } catch (_: java.security.NoSuchAlgorithmException) {
                    // Algorithm unavailable on this JCA provider
                }
            }
        }
        throw KNodeException("Unsupported private key format '$kind'", code = "ERR_TLS_INVALID_KEY")
    }

    private fun buildBaseTrustManager(options: KNodeTlsOptions): X509TrustManager {
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        if (options.ca.isNotEmpty()) {
            val ks = KeyStore.getInstance(KeyStore.getDefaultType())
            ks.load(null, null)
            val cf = CertificateFactory.getInstance("X.509")
            var idx = 0
            for (caBuf in options.ca) {
                for (der in PemCertParser.extractPemBlocks(caBuf.toByteArray(), "CERTIFICATE")) {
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

    private fun applyVersionBounds(params: SSLParameters, minV: String?, maxV: String?) {
        if (minV == null && maxV == null) return
        val order = listOf("TLSv1", "TLSv1.1", "TLSv1.2", "TLSv1.3")
        val minIdx = minV?.let { order.indexOf(it) }?.takeIf { it >= 0 } ?: 2
        val maxIdx = maxV?.let { order.indexOf(it) }?.takeIf { it >= 0 } ?: 3
        if (minIdx <= maxIdx) {
            params.protocols = order.subList(minIdx, maxIdx + 1).toTypedArray()
        }
    }

    private fun applyAlpnProtocols(params: SSLParameters, protocols: List<String>) {
        if (protocols.isEmpty()) return
        try {
            val m = SSLParameters::class.java.getMethod("setApplicationProtocols", Array<String>::class.java)
            m.invoke(params, protocols.toTypedArray())
        } catch (_: NoSuchMethodException) {
            // Android API < 29 lacks SSLParameters.setApplicationProtocols
        }
    }

    private fun queryAlpnProtocol(socket: SSLSocket): String? {
        return try {
            val m = SSLSocket::class.java.getMethod("getApplicationProtocol")
            (m.invoke(socket) as? String)?.takeIf { it.isNotEmpty() }
        } catch (_: NoSuchMethodException) {
            null
        }
    }

    private fun isNumericIp(host: String): Boolean =
        host.all { it.isDigit() || it == '.' || it == ':' } && ('.' in host || ':' in host)

    private fun mapTlsIoException(syscall: String, err: IOException): KNodeSystemException {
        val code = when (err) {
            is SSLException -> "ERR_TLS_HANDSHAKE"
            is java.net.ConnectException -> "ECONNREFUSED"
            is java.net.BindException -> "EADDRINUSE"
            is java.net.SocketTimeoutException -> "ETIMEDOUT"
            else -> "EIO"
        }
        return KNodeSystemException(code, -1, syscall, message = err.message ?: "$syscall failed", cause = err)
    }

    private inner class JvmSslListener(
        private val server: SSLServerSocket,
        private val tlsOptions: KNodeTlsOptions
    ) : TlsTransportListener {
        private val closed = AtomicBoolean(false)

        override val boundAddress: KNodeSocketAddress by lazy {
            val addr = server.localSocketAddress as? InetSocketAddress
            val ip = addr?.address
            KNodeSocketAddress(
                address = ip?.hostAddress ?: "0.0.0.0",
                family = if (ip is Inet6Address) "IPv6" else "IPv4",
                port = server.localPort
            )
        }

        override fun acceptNext(): TlsTransportConnection? {
            val client = try {
                server.accept() as SSLSocket
            } catch (err: SocketException) {
                if (closed.get() || server.isClosed) return null
                throw mapTlsIoException("accept", err)
            } catch (err: IOException) {
                if (closed.get() || server.isClosed) return null
                throw mapTlsIoException("accept", err)
            }
            try {
                client.startHandshake()
                return JvmSslConnection(
                    socket = client,
                    authorized = !tlsOptions.requestCert || !tlsOptions.rejectUnauthorized,
                    authorizationError = null
                )
            } catch (err: Throwable) {
                runCatching { client.close() }
                throw TlsClientHandshakeException(err)
            }
        }

        override fun close() {
            if (closed.compareAndSet(false, true)) {
                try {
                    server.close()
                } catch (_: IOException) {
                    // Teardown
                }
            }
        }
    }

    private inner class JvmSslConnection(
        private val socket: SSLSocket,
        override val authorized: Boolean,
        override val authorizationError: String?
    ) : TlsTransportConnection {
        private val input = socket.inputStream
        private val output = socket.outputStream
        private val closed = AtomicBoolean(false)

        override val localAddress: String? get() = socket.localAddress?.hostAddress
        override val localPort: Int? get() = socket.localPort.takeIf { it > 0 }
        override val remoteAddress: String? get() = socket.inetAddress?.hostAddress
        override val remotePort: Int? get() = socket.port.takeIf { it > 0 }
        override val remoteFamily: String? get() = if (socket.inetAddress is Inet6Address) "IPv6" else "IPv4"
        override val alpnProtocol: String? get() = queryAlpnProtocol(socket)
        override val protocol: String? get() = socket.session?.protocol
        override val cipherName: String? get() = socket.session?.cipherSuite

        override fun getPeerCertificate(detailed: Boolean): KNodeTlsPeerCertificate? {
            val certs = try {
                socket.session?.peerCertificates
            } catch (_: javax.net.ssl.SSLPeerUnverifiedException) {
                null
            } ?: return null
            val first = certs.firstOrNull() as? X509Certificate ?: return null
            return PemCertParser.decodePeerCertificateDer(first.encoded, detailed)
        }

        override fun readChunk(maxBytes: Int): ByteArray? {
            val buf = ByteArray(maxBytes.coerceAtLeast(1024))
            val n = try {
                input.read(buf)
            } catch (err: IOException) {
                if (closed.get() || socket.isClosed) return null
                throw mapTlsIoException("read", err)
            }
            if (n < 0) return null
            return buf.copyOf(n)
        }

        override fun writeBytes(data: ByteArray) {
            try {
                output.write(data)
                output.flush()
            } catch (err: IOException) {
                throw mapTlsIoException("write", err)
            }
        }

        override fun shutdownWrite(): Boolean {
            if (closed.get() || socket.isClosed) return true
            return try {
                output.flush()
                try {
                    socket.shutdownOutput()
                    true
                } catch (_: UnsupportedOperationException) {
                    // JSSE SSLSocket does not support half-close via shutdownOutput();
                    // preserve the read stream so pending incoming records can still be read.
                    false
                }
            } catch (_: IOException) {
                // Socket may already be closed
                true
            }
        }

        override fun close() {
            if (closed.compareAndSet(false, true)) {
                try {
                    socket.close()
                } catch (_: IOException) {
                    // Close teardown
                }
            }
        }

        override fun setNoDelay(noDelay: Boolean) {
            socket.tcpNoDelay = noDelay
        }

        override fun setKeepAlive(enable: Boolean, initialDelayMs: Long) {
            socket.keepAlive = enable
        }
    }
}
