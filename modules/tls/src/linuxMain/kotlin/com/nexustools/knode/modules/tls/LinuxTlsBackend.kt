@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.tls

import com.nexustools.knode.desktop.linux.PosixDynamicLibraryLoader
import com.nexustools.knode.desktop.linux.PosixErrnoTranslator
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.model.KNodeTlsPeerCertificate
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.StableRef
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.asStableRef
import kotlinx.cinterop.convert
import kotlinx.cinterop.cstr
import kotlinx.cinterop.get
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.posix.AF_INET
import platform.posix.AF_INET6
import platform.posix.AF_UNSPEC
import platform.posix.AI_PASSIVE
import platform.posix.IPPROTO_IPV6
import platform.posix.IPPROTO_TCP
import platform.posix.IPV6_V6ONLY
import platform.posix.NI_NUMERICHOST
import platform.posix.NI_NUMERICSERV
import platform.posix.SHUT_RDWR
import platform.posix.SHUT_WR
import platform.posix.SOCK_STREAM
import platform.posix.SOL_SOCKET
import platform.posix.SO_KEEPALIVE
import platform.posix.SO_REUSEADDR
import platform.posix.TCP_NODELAY
import platform.posix.accept
import platform.posix.addrinfo
import platform.posix.bind
import platform.posix.close
import platform.posix.connect
import platform.posix.freeaddrinfo
import platform.posix.getaddrinfo
import platform.posix.getnameinfo
import platform.posix.getpeername
import platform.posix.getsockname
import platform.posix.listen
import platform.posix.posix_errno
import platform.posix.setsockopt
import platform.posix.shutdown
import platform.posix.sockaddr
import platform.posix.sockaddr_storage
import platform.posix.socket
import platform.posix.socklen_tVar

internal class LinuxTlsBackend : TlsPlatformBackend {
    override fun connectTls(options: KNodeTlsConnectOptions): TlsTransportConnection {
        ensureOpenSslInit()
        val fd = connectTcp(options.host, options.port)
        val ctx = fnSslCtxNew(fnTlsClientMethod())
            ?: run {
                close(fd)
                throw KNodeException("SSL_CTX_new failed", code = "ERR_TLS_CTX")
            }
        var ssl: COpaquePointer? = null
        var ownershipTransferred = false
        try {
            configureCustomCa(ctx, options.ca)
            if (options.rejectUnauthorized) {
                fnSslCtxSetVerify(ctx, SSL_VERIFY_PEER, null)
            } else {
                fnSslCtxSetVerify(ctx, SSL_VERIFY_NONE, null)
            }
            if (options.alpnProtocols.isNotEmpty()) {
                val wire = encodeAlpnWire(options.alpnProtocols)
                wire.usePinned { wPin ->
                    fnSslCtxSetAlpnProtos(ctx, wPin.addressOf(0), wire.size.toUInt())
                }
            }

            ssl = fnSslNew(ctx) ?: throw KNodeException("SSL_new failed", code = "ERR_TLS_NEW")
            fnSslSetFd(ssl, fd)
            val sni = options.servername ?: options.host
            memScoped {
                fnSslCtrl(ssl, SSL_CTRL_SET_TLSEXT_HOSTNAME.toInt(), 0, sni.cstr.ptr)
            }
            if (fnSslConnect(ssl) != 1) {
                val verr = fnSslGetVerifyResult(ssl)
                throw KNodeException("SSL_connect failed (verify=$verr)", code = "ERR_TLS_HANDSHAKE")
            }
            val verifyRes = fnSslGetVerifyResult(ssl)
            val peerAuthorized = verifyRes == 0L
            val authErr = if (peerAuthorized) null else "X509_VERIFY_$verifyRes"
            if (options.rejectUnauthorized && !peerAuthorized) {
                throw KNodeException("TLS verification failed: $authErr", code = "DEPTH_ZERO_SELF_SIGNED_CERT")
            }

            ownershipTransferred = true
            return LinuxTlsConnection(fd, ctx, ssl, peerAuthorized, authErr, serverResources = null)
        } finally {
            if (!ownershipTransferred) {
                ssl?.let { fnSslFree(it) }
                fnSslCtxFree(ctx)
                close(fd)
            }
        }
    }

    override fun listenTls(
        tlsOptions: KNodeTlsOptions,
        host: String,
        port: Int,
        backlog: Int,
        exclusive: Boolean,
        ipv6Only: Boolean
    ): TlsTransportListener {
        ensureOpenSslInit()
        val ctx = fnSslCtxNew(fnTlsServerMethod())
            ?: throw KNodeException("SSL_CTX_new(server) failed", code = "ERR_TLS_CTX")
        var fd = -1
        var alpnHolder: StableRef<ByteArray>? = null
        try {
            loadServerCredentials(ctx, tlsOptions)
            if (tlsOptions.alpnProtocols.isNotEmpty()) {
                val wire = encodeAlpnWire(tlsOptions.alpnProtocols)
                val ref = StableRef.create(wire)
                alpnHolder = ref
                fnSslCtxSetAlpnSelectCb(ctx, alpnSelectCallback, ref.asCPointer())
            }
            fd = bindAndListen(host, port, backlog, exclusive, ipv6Only)
            val bound = querySocketAddress(fd) ?: KNodeSocketAddress(host, "IPv4", port)
            return LinuxTlsListener(fd, bound, ctx, alpnHolder)
        } catch (err: Throwable) {
            alpnHolder?.dispose()
            if (fd >= 0) close(fd)
            fnSslCtxFree(ctx)
            throw err
        }
    }

    override fun getCiphers(): List<String> = listOf(
        "TLS_AES_256_GCM_SHA384",
        "TLS_AES_128_GCM_SHA256",
        "TLS_CHACHA20_POLY1305_SHA256",
        "ECDHE-RSA-AES256-GCM-SHA384",
        "ECDHE-RSA-AES128-GCM-SHA256",
        "ECDHE-ECDSA-AES256-GCM-SHA384",
        "ECDHE-ECDSA-AES128-GCM-SHA256"
    )

    private class LinuxTlsListener(
        private val listenFd: Int,
        override val boundAddress: KNodeSocketAddress,
        private val serverCtx: COpaquePointer,
        private val alpnHolder: StableRef<ByteArray>?
    ) : TlsTransportListener {
        private val closeLock = KNodePlatformLock()
        private var closed = false

        override fun acceptNext(): TlsTransportConnection? {
            while (!closeLock.withLock { closed }) {
                val clientFd = accept(listenFd, null, null)
                if (clientFd < 0) {
                    if (closeLock.withLock { closed }) return null
                    throw PosixErrnoTranslator.toSystemException("accept", posix_errno())
                }
                val ssl = fnSslNew(serverCtx)
                if (ssl == null) {
                    close(clientFd)
                    throw KNodeException("SSL_new(server) failed", code = "ERR_TLS_ACCEPT")
                }
                fnSslSetFd(ssl, clientFd)
                if (fnSslAccept(ssl) != 1) {
                    fnSslFree(ssl)
                    close(clientFd)
                    throw TlsClientHandshakeException(
                        KNodeException("SSL_accept handshake failed", code = "ERR_TLS_HANDSHAKE")
                    )
                }
                return LinuxTlsConnection(clientFd, ctx = null, ssl = ssl, authorized = true, authorizationError = null, serverResources = null)
            }
            return null
        }

        override fun close() {
            val doClose = closeLock.withLock {
                if (closed) false else {
                    closed = true
                    true
                }
            }
            if (doClose) {
                shutdown(listenFd, SHUT_RDWR)
                close(listenFd)
                fnSslCtxFree(serverCtx)
                alpnHolder?.dispose()
            }
        }
    }

    private class LinuxTlsConnection(
        private val fd: Int,
        private val ctx: COpaquePointer?,
        private val ssl: COpaquePointer,
        override val authorized: Boolean,
        override val authorizationError: String?,
        private val serverResources: AutoCloseable?
    ) : TlsTransportConnection {
        private val closeLock = KNodePlatformLock()
        private var closed = false

        override val localAddress: String?
            get() = querySocketAddress(fd)?.address

        override val localPort: Int?
            get() = querySocketAddress(fd)?.port

        override val remoteAddress: String?
            get() = queryPeerAddress(fd)?.address

        override val remotePort: Int?
            get() = queryPeerAddress(fd)?.port

        override val remoteFamily: String?
            get() = queryPeerAddress(fd)?.family

        override val alpnProtocol: String?
            get() = memScoped {
                val dataVar = alloc<CPointerVar<UByteVar>>()
                val lenVar = alloc<UIntVar>()
                fnSslGet0AlpnSelected(ssl, dataVar.ptr, lenVar.ptr)
                val ptr = dataVar.value ?: return null
                val len = lenVar.value.toInt()
                if (len <= 0) return null
                ByteArray(len) { ptr[it].toByte() }.decodeToString()
            }

        override val protocol: String?
            get() = fnSslGetVersion(ssl)?.toKString()

        override val cipherName: String?
            get() {
                val c = fnSslGetCurrentCipher(ssl) ?: return null
                return fnSslCipherGetName(c)?.toKString()
            }

        override fun getPeerCertificate(detailed: Boolean): KNodeTlsPeerCertificate? {
            val x509 = fnSslGetPeerCertificate(ssl) ?: return null
            return memScoped {
                try {
                    val outVar = alloc<CPointerVar<UByteVar>>()
                    outVar.value = null
                    val derLen = fnI2dX509(x509, outVar.ptr)
                    val ptr = outVar.value ?: return null
                    try {
                        val der = ByteArray(derLen) { ptr[it].toByte() }
                        PemCertParser.decodePeerCertificateDer(der, detailed)
                    } finally {
                        fnCryptoFree(ptr)
                    }
                } finally {
                    fnX509Free(x509)
                }
            }
        }

        override fun readChunk(maxBytes: Int): ByteArray? {
            if (maxBytes <= 0) return ByteArray(0)
            val buf = ByteArray(maxBytes)
            val n = buf.usePinned { pin -> fnSslRead(ssl, pin.addressOf(0), maxBytes) }
            if (n > 0) return buf.copyOf(n)
            if (lock.isClosed()) return null
            val sslErr = fnSslGetError(ssl, n)
            if (sslErr == SSL_ERROR_ZERO_RETURN) return null
            if (sslErr == SSL_ERROR_SYSCALL && n == 0) return null
            throw KNodeException("SSL_read failed (err=$sslErr)", code = "ERR_TLS_READ")
        }

        private fun KNodePlatformLock.isClosed(): Boolean = withLock { closed }
        private val lock: KNodePlatformLock get() = closeLock

        override fun writeBytes(data: ByteArray) {
            if (data.isEmpty()) return
            var off = 0
            data.usePinned { pin ->
                while (off < data.size) {
                    val sent = fnSslWrite(ssl, pin.addressOf(off), data.size - off)
                    if (sent <= 0) {
                        val sslErr = fnSslGetError(ssl, sent)
                        throw KNodeException("SSL_write failed (err=$sslErr)", code = "ERR_TLS_WRITE")
                    }
                    off += sent
                }
            }
        }

        override fun shutdownWrite(): Boolean {
            if (!closeLock.withLock { closed }) {
                fnSslShutdown(ssl)
                shutdown(fd, SHUT_WR)
            }
            return true
        }

        override fun close() {
            val doClose = closeLock.withLock {
                if (closed) false else {
                    closed = true
                    true
                }
            }
            if (doClose) {
                shutdown(fd, SHUT_RDWR)
                fnSslFree(ssl)
                ctx?.let { fnSslCtxFree(it) }
                close(fd)
                serverResources?.close()
            }
        }

        override fun setNoDelay(noDelay: Boolean) {
            memScoped {
                val v = alloc<IntVar>()
                v.value = if (noDelay) 1 else 0
                setsockopt(fd, IPPROTO_TCP, TCP_NODELAY, v.ptr, 4u)
            }
        }

        override fun setKeepAlive(enable: Boolean, initialDelayMs: Long) {
            memScoped {
                val v = alloc<IntVar>()
                v.value = if (enable) 1 else 0
                setsockopt(fd, SOL_SOCKET, SO_KEEPALIVE, v.ptr, 4u)
            }
        }
    }

    private companion object {
        const val SSL_VERIFY_NONE = 0
        const val SSL_VERIFY_PEER = 1
        const val SSL_ERROR_ZERO_RETURN = 6
        const val SSL_ERROR_SYSCALL = 5
        const val SSL_CTRL_SET_TLSEXT_HOSTNAME = 55L
        const val SSL_CTRL_EXTRA_CHAIN_CERT = 14L
        const val SSL_TLSEXT_ERR_OK = 0
        const val SSL_TLSEXT_ERR_NOACK = 3

        private var osslInited = false
        private val osslInitLock = KNodePlatformLock()

        private fun ensureOpenSslInit() {
            osslInitLock.withLock {
                if (!osslInited) {
                    fnOpenSslInitSsl(0uL, null)
                    osslInited = true
                }
            }
        }

        private val libssl: COpaquePointer by lazy {
            PosixDynamicLibraryLoader.openLibraryOrNull("libssl.so.3")
                ?: PosixDynamicLibraryLoader.openLibraryOrNull("libssl.so.1.1")
                ?: PosixDynamicLibraryLoader.openLibrary("libssl.so")
        }

        private val libcrypto: COpaquePointer by lazy {
            PosixDynamicLibraryLoader.openLibraryOrNull("libcrypto.so.3")
                ?: PosixDynamicLibraryLoader.openLibraryOrNull("libcrypto.so.1.1")
                ?: PosixDynamicLibraryLoader.openLibrary("libcrypto.so")
        }

        private fun sslSym(name: String): COpaquePointer =
            PosixDynamicLibraryLoader.findSymbol(libssl, name)
                ?: throw KNodeSystemException("ENOSYS", -38, name, "Missing libssl symbol $name")

        private fun cryptoSym(name: String): COpaquePointer =
            PosixDynamicLibraryLoader.findSymbol(libcrypto, name)
                ?: throw KNodeSystemException("ENOSYS", -38, name, "Missing libcrypto symbol $name")

        private val fnOpenSslInitSsl: CPointer<CFunction<(ULong, COpaquePointer?) -> Int>> by lazy { sslSym("OPENSSL_init_ssl").reinterpret() }
        private val fnTlsClientMethod: CPointer<CFunction<() -> COpaquePointer>> by lazy { sslSym("TLS_client_method").reinterpret() }
        private val fnTlsServerMethod: CPointer<CFunction<() -> COpaquePointer>> by lazy { sslSym("TLS_server_method").reinterpret() }
        private val fnSslCtxNew: CPointer<CFunction<(COpaquePointer) -> COpaquePointer?>> by lazy { sslSym("SSL_CTX_new").reinterpret() }
        private val fnSslCtxFree: CPointer<CFunction<(COpaquePointer) -> Unit>> by lazy { sslSym("SSL_CTX_free").reinterpret() }
        private val fnSslCtxCtrl: CPointer<CFunction<(COpaquePointer, Int, Long, COpaquePointer?) -> Long>> by lazy { sslSym("SSL_CTX_ctrl").reinterpret() }
        private val fnSslCtxSetVerify: CPointer<CFunction<(COpaquePointer, Int, COpaquePointer?) -> Unit>> by lazy { sslSym("SSL_CTX_set_verify").reinterpret() }
        private val fnSslCtxSetDefaultVerifyPaths: CPointer<CFunction<(COpaquePointer) -> Int>> by lazy { sslSym("SSL_CTX_set_default_verify_paths").reinterpret() }
        private val fnSslCtxGetCertStore: CPointer<CFunction<(COpaquePointer) -> COpaquePointer?>> by lazy { sslSym("SSL_CTX_get_cert_store").reinterpret() }
        private val fnSslCtxUseCertificate: CPointer<CFunction<(COpaquePointer, COpaquePointer) -> Int>> by lazy { sslSym("SSL_CTX_use_certificate").reinterpret() }
        private val fnSslCtxUsePrivateKey: CPointer<CFunction<(COpaquePointer, COpaquePointer) -> Int>> by lazy { sslSym("SSL_CTX_use_PrivateKey").reinterpret() }
        private val fnSslCtxSetAlpnProtos: CPointer<CFunction<(COpaquePointer, COpaquePointer, UInt) -> Int>> by lazy { sslSym("SSL_CTX_set_alpn_protos").reinterpret() }
        private val fnSslCtxSetAlpnSelectCb: CPointer<CFunction<(COpaquePointer, COpaquePointer, COpaquePointer) -> Unit>> by lazy { sslSym("SSL_CTX_set_alpn_select_cb").reinterpret() }

        private val fnSslNew: CPointer<CFunction<(COpaquePointer) -> COpaquePointer?>> by lazy { sslSym("SSL_new").reinterpret() }
        private val fnSslFree: CPointer<CFunction<(COpaquePointer) -> Unit>> by lazy { sslSym("SSL_free").reinterpret() }
        private val fnSslSetFd: CPointer<CFunction<(COpaquePointer, Int) -> Int>> by lazy { sslSym("SSL_set_fd").reinterpret() }
        private val fnSslCtrl: CPointer<CFunction<(COpaquePointer, Int, Long, COpaquePointer?) -> Long>> by lazy { sslSym("SSL_ctrl").reinterpret() }
        private val fnSslConnect: CPointer<CFunction<(COpaquePointer) -> Int>> by lazy { sslSym("SSL_connect").reinterpret() }
        private val fnSslAccept: CPointer<CFunction<(COpaquePointer) -> Int>> by lazy { sslSym("SSL_accept").reinterpret() }
        private val fnSslRead: CPointer<CFunction<(COpaquePointer, COpaquePointer, Int) -> Int>> by lazy { sslSym("SSL_read").reinterpret() }
        private val fnSslWrite: CPointer<CFunction<(COpaquePointer, COpaquePointer, Int) -> Int>> by lazy { sslSym("SSL_write").reinterpret() }
        private val fnSslShutdown: CPointer<CFunction<(COpaquePointer) -> Int>> by lazy { sslSym("SSL_shutdown").reinterpret() }
        private val fnSslGetError: CPointer<CFunction<(COpaquePointer, Int) -> Int>> by lazy { sslSym("SSL_get_error").reinterpret() }
        private val fnSslGetVerifyResult: CPointer<CFunction<(COpaquePointer) -> Long>> by lazy { sslSym("SSL_get_verify_result").reinterpret() }
        private val fnSslGetPeerCertificate: CPointer<CFunction<(COpaquePointer) -> COpaquePointer?>> by lazy {
            (PosixDynamicLibraryLoader.findSymbol(libssl, "SSL_get1_peer_certificate")
                ?: sslSym("SSL_get_peer_certificate")).reinterpret()
        }
        private val fnSslGet0AlpnSelected: CPointer<CFunction<(COpaquePointer, CPointer<CPointerVar<UByteVar>>, CPointer<UIntVar>) -> Unit>> by lazy { sslSym("SSL_get0_alpn_selected").reinterpret() }
        private val fnSslGetVersion: CPointer<CFunction<(COpaquePointer) -> CPointer<ByteVar>?>> by lazy { sslSym("SSL_get_version").reinterpret() }
        private val fnSslGetCurrentCipher: CPointer<CFunction<(COpaquePointer) -> COpaquePointer?>> by lazy { sslSym("SSL_get_current_cipher").reinterpret() }
        private val fnSslCipherGetName: CPointer<CFunction<(COpaquePointer) -> CPointer<ByteVar>?>> by lazy { sslSym("SSL_CIPHER_get_name").reinterpret() }

        private val fnD2iX509: CPointer<CFunction<(COpaquePointer?, CPointer<CPointerVar<UByteVar>>, Long) -> COpaquePointer?>> by lazy { cryptoSym("d2i_X509").reinterpret() }
        private val fnI2dX509: CPointer<CFunction<(COpaquePointer, CPointer<CPointerVar<UByteVar>>) -> Int>> by lazy { cryptoSym("i2d_X509").reinterpret() }
        private val fnX509Free: CPointer<CFunction<(COpaquePointer) -> Unit>> by lazy { cryptoSym("X509_free").reinterpret() }
        private val fnX509StoreAddCert: CPointer<CFunction<(COpaquePointer, COpaquePointer) -> Int>> by lazy { cryptoSym("X509_STORE_add_cert").reinterpret() }
        private val fnBioNewMemBuf: CPointer<CFunction<(COpaquePointer, Int) -> COpaquePointer?>> by lazy { cryptoSym("BIO_new_mem_buf").reinterpret() }
        private val fnBioFree: CPointer<CFunction<(COpaquePointer) -> Int>> by lazy { cryptoSym("BIO_free").reinterpret() }
        private val fnPemReadBioPrivateKey: CPointer<CFunction<(COpaquePointer, COpaquePointer?, COpaquePointer?, COpaquePointer?) -> COpaquePointer?>> by lazy { cryptoSym("PEM_read_bio_PrivateKey").reinterpret() }
        private val fnEvpPkeyFree: CPointer<CFunction<(COpaquePointer) -> Unit>> by lazy { cryptoSym("EVP_PKEY_free").reinterpret() }
        private val fnCryptoFree: CPointer<CFunction<(COpaquePointer) -> Unit>> by lazy { cryptoSym("CRYPTO_free").reinterpret() }

        private val alpnSelectCallback = staticCFunction<
            COpaquePointer, CPointer<CPointerVar<UByteVar>>, CPointer<UByteVar>, CPointer<UByteVar>, UInt, COpaquePointer, Int
        > { _, out, outlen, inPtr, inLen, arg ->
            val serverWire = arg.asStableRef<ByteArray>().get()
            var sOff = 0
            while (sOff < serverWire.size) {
                val sLen = serverWire[sOff].toInt() and 0xFF
                sOff++
                if (sOff + sLen > serverWire.size) break
                var cOff = 0
                while (cOff < inLen.toInt()) {
                    val cLen = inPtr[cOff].toInt() and 0xFF
                    cOff++
                    if (cOff + cLen > inLen.toInt()) break
                    if (cLen == sLen) {
                        var match = true
                        for (k in 0 until cLen) {
                            if (inPtr[cOff + k].toByte() != serverWire[sOff + k]) {
                                match = false
                                break
                            }
                        }
                        if (match) {
                            out.pointed.value = (inPtr + cOff)!!
                            outlen.pointed.value = cLen.toUByte()
                            return@staticCFunction SSL_TLSEXT_ERR_OK
                        }
                    }
                    cOff += cLen
                }
                sOff += sLen
            }
            SSL_TLSEXT_ERR_NOACK
        }

        private operator fun CPointer<UByteVar>.plus(offset: Int): CPointer<UByteVar>? =
            kotlinx.cinterop.interpretCPointer<UByteVar>(rawValue + offset.toLong())

        private fun configureCustomCa(ctx: COpaquePointer, caBuffers: List<com.nexustools.knode.buffer.KNodeBuffer>) {
            if (caBuffers.isEmpty()) {
                fnSslCtxSetDefaultVerifyPaths(ctx)
                return
            }
            val store = fnSslCtxGetCertStore(ctx) ?: return
            for (buf in caBuffers) {
                for (der in PemCertParser.extractPemBlocks(buf.toByteArray(), "CERTIFICATE")) {
                    val x509 = parseX509Der(der) ?: continue
                    try {
                        fnX509StoreAddCert(store, x509)
                    } finally {
                        fnX509Free(x509)
                    }
                }
            }
        }

        private fun loadServerCredentials(ctx: COpaquePointer, options: KNodeTlsOptions) {
            val certBuf = options.cert ?: throw KNodeException("tls.createServer requires a certificate", code = "ERR_TLS_CERT_MISSING")
            val certs = PemCertParser.extractPemBlocks(certBuf.toByteArray(), "CERTIFICATE")
            if (certs.isEmpty()) throw KNodeException("tls.createServer requires a certificate", code = "ERR_TLS_CERT_MISSING")
            for (i in certs.indices) {
                val x509 = parseX509Der(certs[i]) ?: throw KNodeException("Invalid X509 cert", code = "ERR_TLS_CERT")
                if (i == 0) {
                    try {
                        if (fnSslCtxUseCertificate(ctx, x509) != 1) {
                            throw KNodeException("SSL_CTX_use_certificate failed", code = "ERR_TLS_CERT")
                        }
                    } finally {
                        fnX509Free(x509)
                    }
                } else {
                    fnSslCtxCtrl(ctx, SSL_CTRL_EXTRA_CHAIN_CERT.toInt(), 0L, x509)
                }
            }
            val keyBuf = options.key ?: throw KNodeException("tls.createServer requires a private key", code = "ERR_TLS_KEY_MISSING")
            val rawKey = keyBuf.toByteArray()
            val pkey = rawKey.usePinned { kPin ->
                val bio = fnBioNewMemBuf(kPin.addressOf(0), rawKey.size)
                    ?: throw KNodeException("BIO_new_mem_buf failed", code = "ERR_TLS_KEY")
                try {
                    fnPemReadBioPrivateKey(bio, null, null, null)
                        ?: throw KNodeException("PEM_read_bio_PrivateKey failed", code = "ERR_TLS_KEY")
                } finally {
                    fnBioFree(bio)
                }
            }
            try {
                if (fnSslCtxUsePrivateKey(ctx, pkey) != 1) {
                    throw KNodeException("SSL_CTX_use_PrivateKey failed", code = "ERR_TLS_KEY")
                }
            } finally {
                fnEvpPkeyFree(pkey)
            }
        }

        private fun parseX509Der(der: ByteArray): COpaquePointer? = memScoped {
            der.usePinned { pin ->
                val pVar = alloc<CPointerVar<UByteVar>>()
                pVar.value = pin.addressOf(0).reinterpret()
                fnD2iX509(null, pVar.ptr, der.size.toLong())
            }
        }

        private fun encodeAlpnWire(protocols: List<String>): ByteArray {
            val parts = protocols.map { it.encodeToByteArray() }.filter { it.isNotEmpty() && it.size < 255 }
            val out = ByteArray(parts.sumOf { 1 + it.size })
            var pos = 0
            for (p in parts) {
                out[pos++] = p.size.toByte()
                p.copyInto(out, pos)
                pos += p.size
            }
            return out
        }

        private fun connectTcp(host: String, port: Int): Int = memScoped {
            val hints = alloc<addrinfo>()
            hints.ai_family = AF_UNSPEC
            hints.ai_socktype = SOCK_STREAM
            hints.ai_protocol = IPPROTO_TCP
            val resVar = alloc<CPointerVar<addrinfo>>()
            val rc = getaddrinfo(host, port.toString(), hints.ptr, resVar.ptr)
            if (rc != 0) throw KNodeException("getaddrinfo failed: $rc", code = "ENOTFOUND")
            val head = resVar.value ?: throw KNodeException("Unable to resolve $host:$port", code = "EAI_NONAME")
            try {
                var cur: CPointer<addrinfo>? = head
                var lastErr = 0
                while (cur != null) {
                    val info = cur.pointed
                    val s = socket(info.ai_family, info.ai_socktype, info.ai_protocol)
                    if (s >= 0) {
                        if (connect(s, info.ai_addr, info.ai_addrlen) == 0) return s
                        lastErr = posix_errno()
                        close(s)
                    } else {
                        lastErr = posix_errno()
                    }
                    cur = info.ai_next
                }
                throw PosixErrnoTranslator.toSystemException("connect", lastErr)
            } finally {
                freeaddrinfo(head)
            }
        }

        private fun bindAndListen(host: String, port: Int, backlog: Int, exclusive: Boolean, ipv6Only: Boolean): Int = memScoped {
            val hints = alloc<addrinfo>()
            hints.ai_family = if (':' in host) AF_INET6 else AF_INET
            hints.ai_socktype = SOCK_STREAM
            hints.ai_protocol = IPPROTO_TCP
            hints.ai_flags = AI_PASSIVE
            val resVar = alloc<CPointerVar<addrinfo>>()
            val rc = getaddrinfo(host, port.toString(), hints.ptr, resVar.ptr)
            if (rc != 0) throw KNodeException("getaddrinfo failed: $rc", code = "ENOTFOUND")
            val head = resVar.value ?: throw KNodeException("Unable to bind $host:$port", code = "EAI_NONAME")
            val s = socket(head.pointed.ai_family, SOCK_STREAM, IPPROTO_TCP)
            if (s < 0) {
                freeaddrinfo(head)
                throw PosixErrnoTranslator.toSystemException("socket", posix_errno())
            }
            try {
                if (!exclusive) {
                    val one = alloc<IntVar>()
                    one.value = 1
                    setsockopt(s, SOL_SOCKET, SO_REUSEADDR, one.ptr, 4u)
                }
                if (head.pointed.ai_family == AF_INET6 && ipv6Only) {
                    val one = alloc<IntVar>()
                    one.value = 1
                    setsockopt(s, IPPROTO_IPV6, IPV6_V6ONLY, one.ptr, 4u)
                }
                if (bind(s, head.pointed.ai_addr, head.pointed.ai_addrlen) != 0) {
                    throw PosixErrnoTranslator.toSystemException("bind", posix_errno())
                }
                if (listen(s, backlog.coerceAtLeast(1)) != 0) {
                    throw PosixErrnoTranslator.toSystemException("listen", posix_errno())
                }
                s
            } catch (err: Throwable) {
                close(s)
                throw err
            } finally {
                freeaddrinfo(head)
            }
        }

        private fun querySocketAddress(fd: Int): KNodeSocketAddress? = memScoped {
            val storage = alloc<sockaddr_storage>()
            val lenVar = alloc<socklen_tVar>()
            lenVar.value = sizeOf<sockaddr_storage>().convert()
            if (getsockname(fd, storage.ptr.reinterpret(), lenVar.ptr) != 0) return null
            formatSockAddr(storage.ptr.reinterpret(), lenVar.value)
        }

        private fun queryPeerAddress(fd: Int): KNodeSocketAddress? = memScoped {
            val storage = alloc<sockaddr_storage>()
            val lenVar = alloc<socklen_tVar>()
            lenVar.value = sizeOf<sockaddr_storage>().convert()
            if (getpeername(fd, storage.ptr.reinterpret(), lenVar.ptr) != 0) return null
            formatSockAddr(storage.ptr.reinterpret(), lenVar.value)
        }

        private fun formatSockAddr(addr: CPointer<sockaddr>, len: platform.posix.socklen_t): KNodeSocketAddress = memScoped {
            val hostBuf = allocArray<ByteVar>(128)
            val servBuf = allocArray<ByteVar>(16)
            val rc = getnameinfo(addr, len, hostBuf, 128u, servBuf, 16u, NI_NUMERICHOST or NI_NUMERICSERV)
            val host = if (rc == 0) hostBuf.toKString() else "0.0.0.0"
            val port = if (rc == 0) servBuf.toKString().toIntOrNull() ?: 0 else 0
            val fam = if (addr.pointed.sa_family.toInt() == AF_INET6) "IPv6" else "IPv4"
            KNodeSocketAddress(host, fam, port)
        }
    }
}
