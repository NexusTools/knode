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
import java.net.Socket
import java.net.SocketException
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyStore
import java.security.NoSuchAlgorithmException
import java.security.PrivateKey
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.InvalidKeySpecException
import java.security.spec.PKCS8EncodedKeySpec
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.KeyManager
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLException
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSession
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509ExtendedTrustManager
import javax.net.ssl.X509TrustManager

internal actual object PlatformTls {
    actual fun connectTls(
        options: KNodeTlsConnectOptions,
        onCancelHook: ((() -> Unit) -> Unit)?
    ): TlsTransportConnection {
        val tlsOpts = KNodeTlsOptions(
            key = options.key,
            cert = options.cert,
            ca = options.ca,
            alpnProtocols = options.alpnProtocols,
            minVersion = options.minVersion,
            maxVersion = options.maxVersion,
            rejectUnauthorized = options.rejectUnauthorized
        )
        val serverAuthErrors = ConcurrentHashMap<Any, String>()
        val clientAuthErrors = ConcurrentHashMap<Any, String>()
        val ctx = buildSslContext(
            options = tlsOpts,
            isServer = false,
            clientAuthErrors = clientAuthErrors,
            serverAuthErrors = serverAuthErrors
        )
        val timeout = options.timeoutMs.toInt().coerceAtLeast(0)
        val plainSocket = Socket()
        val rawSocket: SSLSocket = try {
            val resolvedHost = InetAddress.getByName(options.host)
            val target = InetSocketAddress(resolvedHost, options.port)
            plainSocket.connect(target, timeout)
            if (timeout > 0) plainSocket.soTimeout = timeout
            val peerHost = options.servername?.takeIf { it.isNotEmpty() }
                ?: options.host.takeIf { it.isNotEmpty() }
                ?: resolvedHost.hostAddress
            ctx.socketFactory.createSocket(plainSocket, peerHost, options.port, true) as SSLSocket
        } catch (err: IOException) {
            closeSocketWithSuppressed(plainSocket, err)
            throw mapTlsIoException("connect", err)
        } catch (err: Exception) {
            closeSocketWithSuppressed(plainSocket, err)
            throw err
        }
        try {
            val params = rawSocket.sslParameters
            val sni = options.servername
            if (!sni.isNullOrEmpty() && !isNumericIp(sni)) {
                params.serverNames = listOf(SNIHostName(sni))
            }
            if (options.rejectUnauthorized) {
                params.endpointIdentificationAlgorithm = "HTTPS"
            }
            applyVersionBounds(params, options.minVersion, options.maxVersion)
            JvmTlsAlpnSupport.applyAlpnProtocols(params, options.alpnProtocols)
            rawSocket.sslParameters = params
            if (timeout > 0) rawSocket.soTimeout = timeout
            rawSocket.startHandshake()
            if (timeout > 0) rawSocket.soTimeout = 0
        } catch (err: IOException) {
            serverAuthErrors.remove(rawSocket)
            rawSocket.close()
            throw mapTlsIoException("connect", err)
        } catch (err: Throwable) {
            serverAuthErrors.remove(rawSocket)
            rawSocket.close()
            throw err
        }
        val authErr = serverAuthErrors.remove(rawSocket)?.takeIf { it.isNotEmpty() }
        return JvmSslConnection(
            socket = rawSocket,
            authorized = authErr == null,
            authorizationError = authErr
        )
    }

    actual fun listenTls(
        tlsOptions: KNodeTlsOptions,
        host: String,
        port: Int,
        backlog: Int,
        exclusive: Boolean,
        ipv6Only: Boolean
    ): TlsTransportListener {
        val clientAuthErrors = ConcurrentHashMap<Any, String>()
        val ctx = buildSslContext(
            options = tlsOptions,
            isServer = true,
            clientAuthErrors = clientAuthErrors,
            serverAuthErrors = null
        )
        val server = ctx.serverSocketFactory.createServerSocket() as SSLServerSocket
        try {
            server.reuseAddress = !exclusive
            if (tlsOptions.requestCert) {
                if (tlsOptions.rejectUnauthorized) {
                    server.needClientAuth = true
                } else {
                    server.wantClientAuth = true
                }
            }
            val params = server.sslParameters
            applyVersionBounds(params, tlsOptions.minVersion, tlsOptions.maxVersion)
            JvmTlsAlpnSupport.applyAlpnProtocols(params, tlsOptions.alpnProtocols)
            server.sslParameters = params
            server.bind(InetSocketAddress(InetAddress.getByName(host), port), backlog.coerceAtLeast(1))
        } catch (err: IOException) {
            server.close()
            throw mapTlsIoException("listen", err)
        }
        return JvmSslListener(server, tlsOptions, clientAuthErrors)
    }

    actual fun getCiphers(): List<String> =
        SSLContext.getDefault().defaultSSLParameters.cipherSuites.toList()

    fun buildSslContext(
            options: KNodeTlsOptions,
            isServer: Boolean,
            clientAuthErrors: ConcurrentHashMap<Any, String>?,
            serverAuthErrors: ConcurrentHashMap<Any, String>?
        ): SSLContext {
            val km: Array<KeyManager>? = buildKeyManagers(options, isServer)
            val trustDelegate = buildBaseTrustManager(options)
            val tm: Array<TrustManager> = if (clientAuthErrors != null || serverAuthErrors != null) {
                arrayOf(object : X509ExtendedTrustManager() {
                    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
                        try {
                            trustDelegate.checkClientTrusted(chain, authType)
                        } catch (err: CertificateException) {
                            if (!isServer || options.rejectUnauthorized) throw err
                        }
                    }

                    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                        try {
                            trustDelegate.checkServerTrusted(chain, authType)
                        } catch (err: CertificateException) {
                            if (isServer || options.rejectUnauthorized) throw err
                        }
                    }

                    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket) {
                        recordClientTrust(socket) {
                            if (trustDelegate is X509ExtendedTrustManager) {
                                trustDelegate.checkClientTrusted(chain, authType, socket)
                            } else {
                                trustDelegate.checkClientTrusted(chain, authType)
                            }
                        }
                    }

                    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine) {
                        recordClientTrust(engine) {
                            if (trustDelegate is X509ExtendedTrustManager) {
                                trustDelegate.checkClientTrusted(chain, authType, engine)
                            } else {
                                trustDelegate.checkClientTrusted(chain, authType)
                            }
                        }
                    }

                    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket) {
                        recordServerTrust(socket) {
                            if (trustDelegate is X509ExtendedTrustManager) {
                                trustDelegate.checkServerTrusted(chain, authType, socket)
                            } else {
                                trustDelegate.checkServerTrusted(chain, authType)
                            }
                        }
                    }

                    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine) {
                        recordServerTrust(engine) {
                            if (trustDelegate is X509ExtendedTrustManager) {
                                trustDelegate.checkServerTrusted(chain, authType, engine)
                            } else {
                                trustDelegate.checkServerTrusted(chain, authType)
                            }
                        }
                    }

                    override fun getAcceptedIssuers(): Array<X509Certificate> = trustDelegate.acceptedIssuers

                    private inline fun recordClientTrust(key: Any, verify: () -> Unit) {
                        try {
                            verify()
                            clientAuthErrors?.set(key, "")
                        } catch (err: CertificateException) {
                            clientAuthErrors?.set(key, err.message ?: "CERT_UNTRUSTED")
                            if (options.rejectUnauthorized) throw err
                        }
                    }

                    private inline fun recordServerTrust(key: Any, verify: () -> Unit) {
                        try {
                            verify()
                            serverAuthErrors?.set(key, "")
                        } catch (err: CertificateException) {
                            serverAuthErrors?.set(key, err.message ?: "CERT_UNTRUSTED")
                            if (options.rejectUnauthorized) throw err
                        }
                    }
                })
            } else {
                arrayOf(trustDelegate)
            }
            val ctx = SSLContext.getInstance("TLS")
            ctx.init(km, tm, null)
            return ctx
        }

        fun evaluateClientCertificateResult(
            session: SSLSession?,
            key: Any,
            requestCert: Boolean,
            clientAuthErrors: ConcurrentHashMap<Any, String>
        ): Pair<Boolean, String?> {
            val recorded = clientAuthErrors.remove(key)
            if (!requestCert) return true to null
            val certs = try {
                session?.peerCertificates
            } catch (_: javax.net.ssl.SSLPeerUnverifiedException) {
                null
            }
            if (certs.isNullOrEmpty()) {
                return false to "ERR_TLS_CERT_MISSING"
            }
            return when (recorded) {
                "" -> true to null
                null -> false to "UNABLE_TO_VERIFY_LEAF_SIGNATURE"
                else -> false to recorded
            }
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
        var lastFailure: GeneralSecurityException? = null
        if (kind == "PKCS8") {
            val spec = PKCS8EncodedKeySpec(der)
            for (alg in listOf("RSA", "EC", "Ed25519")) {
                try {
                    return KeyFactory.getInstance(alg).generatePrivate(spec)
                } catch (err: InvalidKeySpecException) {
                    lastFailure = err
                } catch (err: NoSuchAlgorithmException) {
                    lastFailure = err
                }
            }
        }
        throw KNodeException(
            "Unsupported private key format '$kind'",
            cause = lastFailure,
            code = "ERR_TLS_INVALID_KEY"
        )
    }

    private fun closeSocketWithSuppressed(sock: Socket, primary: Throwable) {
        if (sock.isClosed) return
        try {
            sock.close()
        } catch (closeErr: IOException) {
            primary.addSuppressed(closeErr)
        }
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

        fun applyVersionBounds(params: SSLParameters, minV: String?, maxV: String?) {
            if (minV == null && maxV == null) return
            val order = listOf("TLSv1", "TLSv1.1", "TLSv1.2", "TLSv1.3")
            val minIdx = minV?.let { order.indexOf(it) }?.takeIf { it >= 0 } ?: 2
            val maxIdx = maxV?.let { order.indexOf(it) }?.takeIf { it >= 0 } ?: 3
            if (minIdx <= maxIdx) {
                params.protocols = order.subList(minIdx, maxIdx + 1).toTypedArray()
            }
        }

        fun isNumericIp(host: String): Boolean =
            host.all { it.isDigit() || it == '.' || it == ':' } && ('.' in host || ':' in host)

        fun mapTlsIoException(syscall: String, err: IOException): KNodeSystemException {
            val code = when (err) {
                is SSLException -> "ERR_TLS_HANDSHAKE"
                is java.net.ConnectException -> "ECONNREFUSED"
                is java.net.BindException -> "EADDRINUSE"
                is java.net.SocketTimeoutException -> "ETIMEDOUT"
                else -> "EIO"
            }
            return KNodeSystemException(code, -1, syscall, message = err.message ?: "$syscall failed", cause = err)
        }

    private class JvmSslListener(
        private val server: SSLServerSocket,
        private val tlsOptions: KNodeTlsOptions,
        private val clientAuthErrors: ConcurrentHashMap<Any, String>
    ) : TlsTransportListener {
        private val closed = AtomicBoolean(false)
        private val closeFailure = AtomicReference<IOException?>(null)

        override val boundAddress: KNodeSocketAddress by lazy {
            val addr = server.localSocketAddress as? InetSocketAddress
            val ip = addr?.address
            KNodeSocketAddress(
                address = ip?.hostAddress ?: "0.0.0.0",
                family = if (ip is Inet6Address) "IPv6" else "IPv4",
                port = server.localPort
            )
        }

        override fun acceptPending(): (() -> TlsTransportConnection)? {
            val client = try {
                server.accept() as SSLSocket
            } catch (err: SocketException) {
                if (closed.get() || server.isClosed) return null
                throw mapTlsIoException("accept", err)
            } catch (err: IOException) {
                if (closed.get() || server.isClosed) return null
                throw mapTlsIoException("accept", err)
            }
            return {
                try {
                    client.startHandshake()
                    val (authorized, authErr) = evaluateClientCertificateResult(
                        session = client.session,
                        key = client,
                        requestCert = tlsOptions.requestCert,
                        clientAuthErrors = clientAuthErrors
                    )
                    JvmSslConnection(
                        socket = client,
                        authorized = authorized,
                        authorizationError = authErr
                    )
                } catch (err: Throwable) {
                    clientAuthErrors.remove(client)
                    try {
                        client.close()
                    } catch (closeErr: IOException) {
                        err.addSuppressed(closeErr)
                    }
                    throw TlsClientHandshakeException(err)
                }
            }
        }

        override fun acceptNext(): TlsTransportConnection? = acceptPending()?.invoke()

        override fun close() {
            if (closed.compareAndSet(false, true) && !server.isClosed) {
                try {
                    server.close()
                } catch (err: IOException) {
                    closeFailure.compareAndSet(null, err)
                }
            }
        }
    }

    private class JvmSslConnection(
        private val socket: SSLSocket,
        override val authorized: Boolean,
        override val authorizationError: String?
    ) : TlsTransportConnection {
        private val input = socket.inputStream
        private val output = socket.outputStream
        private val closed = AtomicBoolean(false)
        private val closeFailure = AtomicReference<IOException?>(null)

        override val localAddress: String? get() = socket.localAddress?.hostAddress
        override val localPort: Int? get() = socket.localPort.takeIf { it > 0 }
        override val remoteAddress: String? get() = socket.inetAddress?.hostAddress
        override val remotePort: Int? get() = socket.port.takeIf { it > 0 }
        override val remoteFamily: String? get() = if (socket.inetAddress is Inet6Address) "IPv6" else "IPv4"
        override val alpnProtocol: String? get() = JvmTlsAlpnSupport.queryAlpnProtocol(socket)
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
            } catch (err: IOException) {
                if (closed.get() || socket.isClosed) {
                    return true
                }
                throw mapTlsIoException("shutdown", err)
            }
        }

        override fun close() {
            if (closed.compareAndSet(false, true) && !socket.isClosed) {
                try {
                    socket.close()
                } catch (err: IOException) {
                    closeFailure.compareAndSet(null, err)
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
