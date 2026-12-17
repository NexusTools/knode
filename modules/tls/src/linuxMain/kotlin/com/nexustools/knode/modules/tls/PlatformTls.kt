@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, KNodeInternalNativeSpi::class)

package com.nexustools.knode.modules.tls

import com.nexustools.knode.desktop.linux.PosixDynamicLibraryLoader
import com.nexustools.knode.desktop.linux.PosixErrnoTranslator
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.model.KNodeTlsPeerCertificate
import com.nexustools.knode.runtime.KNodeInternalNativeSpi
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
import platform.posix.EINTR
import platform.posix.FD_CLOEXEC
import platform.posix.F_GETFD
import platform.posix.F_GETFL
import platform.posix.F_SETFD
import platform.posix.F_SETFL
import platform.posix.IPPROTO_IPV6
import platform.posix.IPPROTO_TCP
import platform.posix.IPV6_V6ONLY
import platform.posix.NI_NUMERICHOST
import platform.posix.NI_NUMERICSERV
import platform.posix.O_NONBLOCK
import platform.posix.POLLIN
import platform.posix.POLLOUT
import platform.posix.SHUT_RDWR
import platform.posix.SHUT_WR
import platform.posix.SOCK_STREAM
import platform.posix.SOL_SOCKET
import platform.posix.SO_KEEPALIVE
import platform.posix.SO_RCVTIMEO
import platform.posix.SO_REUSEADDR
import platform.posix.SO_SNDTIMEO
import platform.posix.TCP_NODELAY
import platform.posix.accept
import platform.posix.addrinfo
import platform.posix.bind
import platform.posix.close
import platform.posix.connect
import platform.posix.fcntl
import platform.posix.freeaddrinfo
import platform.posix.getaddrinfo
import platform.posix.getnameinfo
import platform.posix.getpeername
import platform.posix.getsockname
import platform.posix.listen
import platform.posix.pipe
import platform.posix.poll
import platform.posix.pollfd
import platform.posix.posix_errno
import platform.posix.setsockopt
import platform.posix.shutdown
import platform.posix.sockaddr
import platform.posix.sockaddr_storage
import platform.posix.socket
import platform.posix.socklen_tVar
import platform.posix.timeval
import platform.posix.write

internal actual object PlatformTls {
    actual fun connectTls(
        options: KNodeTlsConnectOptions,
        onCancelHook: ((() -> Unit) -> Unit)?
    ): TlsTransportConnection {
        ensureOpenSslInit()
        val fd = connectTcp(options.host, options.port, options.timeoutMs)
        val ctx = fnSslCtxNew(fnTlsClientMethod())
            ?: run {
                close(fd)
                throw KNodeException("SSL_CTX_new failed", code = "ERR_TLS_CTX")
            }
        var ssl: COpaquePointer? = null
        var ownershipTransferred = false
        try {
            applyProtocolBounds(ctx, options.minVersion, options.maxVersion)
            configureCustomCa(ctx, options.ca)
            configureClientCertAndKey(ctx, options.cert, options.key)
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
            configureClientVerification(ssl, options.host, options.servername, options.rejectUnauthorized)
            fnErrClearError?.invoke()
            if (fnSslConnect(ssl) != 1) {
                val verr = fnSslGetVerifyResult(ssl)
                fnErrClearError?.invoke()
                throw KNodeException("SSL_connect failed (verify=$verr)", code = "ERR_TLS_HANDSHAKE")
            }
            if (options.timeoutMs > 0L) {
                setSocketTimeout(fd, 0L)
            }
            val verifyRes = fnSslGetVerifyResult(ssl)
            val peerAuthorized = verifyRes == 0L
            val authErr = if (peerAuthorized) null else "X509_VERIFY_$verifyRes"
            if (options.rejectUnauthorized && !peerAuthorized) {
                throw KNodeException("TLS verification failed: $authErr", code = "DEPTH_ZERO_SELF_SIGNED_CERT")
            }

            ownershipTransferred = true
            return LinuxTlsConnection(fd, ctx, ssl, peerAuthorized, authErr, sharedListenerCtx = null)
        } finally {
            if (!ownershipTransferred) {
                ssl?.let { fnSslFree(it) }
                fnSslCtxFree(ctx)
                close(fd)
            }
        }
    }

    actual fun listenTls(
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
            applyProtocolBounds(ctx, tlsOptions.minVersion, tlsOptions.maxVersion)
            configureCustomCa(ctx, tlsOptions.ca)
            configureServerVerify(ctx, tlsOptions)
            loadServerCredentials(ctx, tlsOptions)
            if (tlsOptions.alpnProtocols.isNotEmpty()) {
                val wire = encodeAlpnWire(tlsOptions.alpnProtocols)
                val ref = StableRef.create(wire)
                alpnHolder = ref
                fnSslCtxSetAlpnSelectCb(ctx, alpnSelectCallback, ref.asCPointer())
            }
            fd = bindAndListen(host, port, backlog, exclusive, ipv6Only)
            val bound = querySocketAddress(fd) ?: KNodeSocketAddress(host, "IPv4", port)
            val sharedCtx = SharedServerSslContext(ctx, alpnHolder)
            return LinuxTlsListener(fd, bound, sharedCtx, tlsOptions)
        } catch (err: Throwable) {
            alpnHolder?.dispose()
            if (fd >= 0) close(fd)
            fnSslCtxFree(ctx)
            throw err
        }
    }

    actual fun getCiphers(): List<String> {
        ensureOpenSslInit()
        val ctx = fnSslCtxNew(fnTlsClientMethod())
            ?: throw KNodeException("SSL_CTX_new failed", code = "ERR_TLS_CTX")
        try {
            val ssl = fnSslNew(ctx) ?: throw KNodeException("SSL_new failed", code = "ERR_TLS_NEW")
            try {
                val stack = fnSslGetCiphers(ssl) ?: return emptyList()
                val num = fnOpenSslSkNum(stack)
                val out = mutableListOf<String>()
                for (i in 0 until num) {
                    val cipher = fnOpenSslSkValue(stack, i) ?: continue
                    val name = fnSslCipherGetName(cipher)?.toKString()
                    if (!name.isNullOrEmpty()) out.add(name)
                }
                return out
            } finally {
                fnSslFree(ssl)
            }
        } finally {
            fnSslCtxFree(ctx)
        }
    }

    internal class SharedServerSslContext(
        val ctx: COpaquePointer,
        private val alpnHolder: StableRef<ByteArray>?
    ) {
        private val lock = KNodePlatformLock()
        private var refs = 1

        fun retain(): Boolean = lock.withLock {
            if (refs <= 0) false else {
                refs++
                true
            }
        }

        fun release() {
            val shouldFree = lock.withLock {
                if (refs <= 0) false else {
                    refs--
                    refs == 0
                }
            }
            if (shouldFree) {
                fnSslCtxFree(ctx)
                alpnHolder?.dispose()
            }
        }
    }

    private class LinuxTlsListener(
        private val listenFd: Int,
        override val boundAddress: KNodeSocketAddress,
        private val sharedCtx: SharedServerSslContext,
        private val tlsOptions: KNodeTlsOptions
    ) : TlsTransportListener {
        private val closeLock = KNodePlatformLock()
        private var closed = false
        private var activeOps = 0

        override fun acceptPending(): (() -> TlsTransportConnection)? {
            while (true) {
                val acquired = closeLock.withLock {
                    if (closed) false else {
                        activeOps++
                        true
                    }
                }
                if (!acquired) return null
                val clientFd = try {
                    accept(listenFd, null, null)
                } catch (err: Throwable) {
                    releaseOp()
                    throw err
                }
                if (clientFd < 0) {
                    val err = posix_errno()
                    val wasClosed = closeLock.withLock { closed }
                    releaseOp()
                    if (wasClosed) return null
                    throw PosixErrnoTranslator.toSystemException("accept", err)
                }
                if (!sharedCtx.retain()) {
                    close(clientFd)
                    releaseOp()
                    return null
                }
                return {
                    var transferred = false
                    var ssl: COpaquePointer? = null
                    try {
                        if (closeLock.withLock { closed }) {
                            throw KNodeException("TLS server closed during handshake", code = "ECONNRESET")
                        }
                        ssl = fnSslNew(sharedCtx.ctx)
                            ?: throw KNodeException("SSL_new(server) failed", code = "ERR_TLS_ACCEPT")
                        fnSslSetFd(ssl, clientFd)
                        fnErrClearError?.invoke()
                        if (fnSslAccept(ssl) != 1) {
                            fnErrClearError?.invoke()
                            throw KNodeException("SSL_accept handshake failed", code = "ERR_TLS_HANDSHAKE")
                        }
                        val (authorized, authErr) = evaluateServerPeerCert(ssl, tlsOptions.requestCert)
                        transferred = true
                        LinuxTlsConnection(
                            fd = clientFd,
                            ctx = null,
                            ssl = ssl,
                            authorized = authorized,
                            authorizationError = authErr,
                            sharedListenerCtx = sharedCtx
                        )
                    } catch (err: Throwable) {
                        if (!transferred) {
                            ssl?.let { fnSslFree(it) }
                            close(clientFd)
                            sharedCtx.release()
                        }
                        throw TlsClientHandshakeException(err)
                    } finally {
                        releaseOp()
                    }
                }
            }
        }

        override fun acceptNext(): TlsTransportConnection? = acceptPending()?.invoke()

        private fun releaseOp() {
            closeLock.withLock {
                if (activeOps > 0) activeOps--
            }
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
                sharedCtx.release()
            }
        }
    }

    private class LinuxTlsConnection(
        private val fd: Int,
        private val ctx: COpaquePointer?,
        private val ssl: COpaquePointer,
        override val authorized: Boolean,
        override val authorizationError: String?,
        private val sharedListenerCtx: SharedServerSslContext?
    ) : TlsTransportConnection {
        private val closeLock = KNodePlatformLock()
        private val sslLock = KNodePlatformLock()
        private var closed = false
        private var activeOps = 0
        private var freed = false
        private val wakeReadFd: Int
        private val wakeWriteFd: Int

        init {
            val fds = memScoped {
                val pair = allocArray<IntVar>(2)
                if (pipe(pair) != 0) {
                    val err = posix_errno()
                    fnSslFree(ssl)
                    ctx?.let { fnSslCtxFree(it) }
                    close(fd)
                    sharedListenerCtx?.release()
                    throw PosixErrnoTranslator.toSystemException("pipe", err)
                }
                pair[0] to pair[1]
            }
            wakeReadFd = fds.first
            wakeWriteFd = fds.second
            configureNonBlockingCloexec(wakeReadFd)
            configureNonBlockingCloexec(wakeWriteFd)
            val fdFl = fcntl(fd, F_GETFL, 0)
            if (fdFl >= 0) {
                fcntl(fd, F_SETFL, fdFl or O_NONBLOCK)
            }
        }

        private fun configureNonBlockingCloexec(targetFd: Int) {
            val fdFlags = fcntl(targetFd, F_GETFD, 0)
            if (fdFlags >= 0) {
                fcntl(targetFd, F_SETFD, fdFlags or FD_CLOEXEC)
            }
            val flFlags = fcntl(targetFd, F_GETFL, 0)
            if (flFlags >= 0) {
                fcntl(targetFd, F_SETFL, flFlags or O_NONBLOCK)
            }
        }

        private fun signalWakePipe(writeFd: Int) {
            if (writeFd < 0) return
            memScoped {
                val b = alloc<ByteVar>()
                b.value = 1
                write(writeFd, b.ptr, 1.convert())
            }
        }

        private fun pollSocketOrWake(fdEvents: Int): Boolean = memScoped {
            val pfds = allocArray<pollfd>(2)
            while (true) {
                if (closeLock.withLock { closed }) return@memScoped false
                pfds[0].fd = fd
                pfds[0].events = fdEvents.toShort()
                pfds[0].revents = 0
                pfds[1].fd = wakeReadFd
                pfds[1].events = POLLIN.toShort()
                pfds[1].revents = 0
                val rc = poll(pfds, 2.convert(), -1)
                if (rc < 0) {
                    if (posix_errno() == EINTR) continue
                    return@memScoped false
                }
                if (closeLock.withLock { closed } || pfds[1].revents.toInt() != 0) {
                    return@memScoped false
                }
                if (pfds[0].revents.toInt() != 0) {
                    return@memScoped true
                }
            }
            false
        }

        private fun acquireIo(): Boolean = closeLock.withLock {
            if (closed) false else {
                activeOps++
                true
            }
        }

        private fun releaseIo() {
            val doFree = closeLock.withLock {
                if (activeOps > 0) activeOps--
                if (closed && activeOps == 0 && !freed) {
                    freed = true
                    true
                } else {
                    false
                }
            }
            if (doFree) {
                freeResources()
            }
        }

        private fun freeResources() {
            fnSslFree(ssl)
            ctx?.let { fnSslCtxFree(it) }
            close(fd)
            if (wakeReadFd >= 0) close(wakeReadFd)
            if (wakeWriteFd >= 0) close(wakeWriteFd)
            sharedListenerCtx?.release()
        }

        override val localAddress: String?
            get() = if (!acquireIo()) null else try {
                querySocketAddress(fd)?.address
            } finally {
                releaseIo()
            }

        override val localPort: Int?
            get() = if (!acquireIo()) null else try {
                querySocketAddress(fd)?.port
            } finally {
                releaseIo()
            }

        override val remoteAddress: String?
            get() = if (!acquireIo()) null else try {
                queryPeerAddress(fd)?.address
            } finally {
                releaseIo()
            }

        override val remotePort: Int?
            get() = if (!acquireIo()) null else try {
                queryPeerAddress(fd)?.port
            } finally {
                releaseIo()
            }

        override val remoteFamily: String?
            get() = if (!acquireIo()) null else try {
                queryPeerAddress(fd)?.family
            } finally {
                releaseIo()
            }

        override val alpnProtocol: String?
            get() {
                if (!acquireIo()) return null
                try {
                    return sslLock.withLock {
                        memScoped {
                            val dataVar = alloc<CPointerVar<UByteVar>>()
                            val lenVar = alloc<UIntVar>()
                            fnSslGet0AlpnSelected(ssl, dataVar.ptr, lenVar.ptr)
                            val ptr = dataVar.value
                            val len = lenVar.value.toInt()
                            if (ptr == null || len <= 0) null else ByteArray(len) { ptr[it].toByte() }.decodeToString()
                        }
                    }
                } finally {
                    releaseIo()
                }
            }

        override val protocol: String?
            get() = if (!acquireIo()) null else try {
                sslLock.withLock { fnSslGetVersion(ssl)?.toKString() }
            } finally {
                releaseIo()
            }

        override val cipherName: String?
            get() = if (!acquireIo()) null else try {
                sslLock.withLock {
                    val c = fnSslGetCurrentCipher(ssl)
                    if (c == null) null else fnSslCipherGetName(c)?.toKString()
                }
            } finally {
                releaseIo()
            }

        override fun getPeerCertificate(detailed: Boolean): KNodeTlsPeerCertificate? {
            if (!acquireIo()) return null
            try {
                val x509 = sslLock.withLock { fnSslGetPeerCertificate(ssl) } ?: return null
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
                            fnCryptoFree(ptr, null, 0)
                        }
                    } finally {
                        fnX509Free(x509)
                    }
                }
            } finally {
                releaseIo()
            }
        }

        override fun readChunk(maxBytes: Int): ByteArray? {
            if (maxBytes <= 0) return ByteArray(0)
            if (!acquireIo()) return null
            try {
                val buf = ByteArray(maxBytes)
                while (!closeLock.withLock { closed }) {
                    val hasPending = sslLock.withLock { fnSslPending(ssl) > 0 }
                    if (!hasPending && !pollSocketOrWake(POLLIN)) {
                        return null
                    }
                    val (n, sslErr) = sslLock.withLock {
                        fnErrClearError?.invoke()
                        val readBytes = buf.usePinned { pin -> fnSslRead(ssl, pin.addressOf(0), maxBytes) }
                        val err = if (readBytes <= 0) fnSslGetError(ssl, readBytes) else 0
                        readBytes to err
                    }
                    if (n > 0) return buf.copyOf(n)
                    when (sslErr) {
                        SSL_ERROR_WANT_READ -> continue
                        SSL_ERROR_WANT_WRITE -> {
                            if (!pollSocketOrWake(POLLOUT)) return null
                        }
                        SSL_ERROR_ZERO_RETURN -> return null
                        SSL_ERROR_SYSCALL -> {
                            if (n == 0 || closeLock.withLock { closed }) return null
                            throw KNodeException("SSL_read failed (err=$sslErr)", code = "ERR_TLS_READ")
                        }
                        else -> {
                            if (closeLock.withLock { closed }) return null
                            throw KNodeException("SSL_read failed (err=$sslErr)", code = "ERR_TLS_READ")
                        }
                    }
                }
                return null
            } finally {
                releaseIo()
            }
        }

        override fun writeBytes(data: ByteArray) {
            if (data.isEmpty()) return
            if (!acquireIo()) throw KNodeException("TLS connection closed", code = "ERR_TLS_WRITE")
            try {
                var off = 0
                data.usePinned { pin ->
                    while (off < data.size) {
                        if (closeLock.withLock { closed }) {
                            throw KNodeException("TLS connection closed", code = "ERR_TLS_WRITE")
                        }
                        val (sent, sslErr) = sslLock.withLock {
                            fnErrClearError?.invoke()
                            val written = fnSslWrite(ssl, pin.addressOf(off), data.size - off)
                            val err = if (written <= 0) fnSslGetError(ssl, written) else 0
                            written to err
                        }
                        if (sent > 0) {
                            off += sent
                            continue
                        }
                        when (sslErr) {
                            SSL_ERROR_WANT_READ -> {
                                if (!pollSocketOrWake(POLLIN)) {
                                    throw KNodeException("TLS connection closed", code = "ERR_TLS_WRITE")
                                }
                            }
                            SSL_ERROR_WANT_WRITE -> {
                                if (!pollSocketOrWake(POLLOUT)) {
                                    throw KNodeException("TLS connection closed", code = "ERR_TLS_WRITE")
                                }
                            }
                            else -> throw KNodeException("SSL_write failed (err=$sslErr)", code = "ERR_TLS_WRITE")
                        }
                    }
                }
            } finally {
                releaseIo()
            }
        }

        override fun shutdownWrite(): Boolean {
            if (!acquireIo()) return true
            try {
                while (!closeLock.withLock { closed }) {
                    val (rc, sslErr) = sslLock.withLock {
                        fnErrClearError?.invoke()
                        val r = fnSslShutdown(ssl)
                        val e = if (r < 0) fnSslGetError(ssl, r) else 0
                        r to e
                    }
                    if (rc >= 0) break
                    when (sslErr) {
                        SSL_ERROR_WANT_READ -> if (!pollSocketOrWake(POLLIN)) break
                        SSL_ERROR_WANT_WRITE -> if (!pollSocketOrWake(POLLOUT)) break
                        else -> break
                    }
                }
                shutdown(fd, SHUT_WR)
                return true
            } finally {
                releaseIo()
            }
        }

        override fun close() {
            val (doShutdown, doFreeNow, wakeFd) = closeLock.withLock {
                if (closed) {
                    Triple(false, false, -1)
                } else {
                    closed = true
                    val freeNow = activeOps == 0 && !freed
                    if (freeNow) freed = true
                    Triple(true, freeNow, wakeWriteFd)
                }
            }
            if (doShutdown) {
                signalWakePipe(wakeFd)
                shutdown(fd, SHUT_RDWR)
                if (doFreeNow) {
                    freeResources()
                }
            }
        }

        override fun setNoDelay(noDelay: Boolean) {
            if (!acquireIo()) return
            try {
                memScoped {
                    val v = alloc<IntVar>()
                    v.value = if (noDelay) 1 else 0
                    setsockopt(fd, IPPROTO_TCP, TCP_NODELAY, v.ptr, 4u)
                }
            } finally {
                releaseIo()
            }
        }

        override fun setKeepAlive(enable: Boolean, initialDelayMs: Long) {
            if (!acquireIo()) return
            try {
                memScoped {
                    val v = alloc<IntVar>()
                    v.value = if (enable) 1 else 0
                    setsockopt(fd, SOL_SOCKET, SO_KEEPALIVE, v.ptr, 4u)
                }
            } finally {
                releaseIo()
            }
        }
    }

    const val SSL_VERIFY_NONE = 0
        const val SSL_VERIFY_PEER = 1
        const val SSL_VERIFY_FAIL_IF_NO_PEER_CERT = 2
        const val SSL_ERROR_WANT_READ = 2
        const val SSL_ERROR_WANT_WRITE = 3
        const val SSL_ERROR_ZERO_RETURN = 6
        const val SSL_ERROR_SYSCALL = 5
        const val SSL_CTRL_SET_TLSEXT_HOSTNAME = 55L
        const val SSL_CTRL_EXTRA_CHAIN_CERT = 14L
        const val SSL_CTRL_SET_MIN_PROTO_VERSION = 123
        const val SSL_CTRL_SET_MAX_PROTO_VERSION = 124
        const val X509_CHECK_FLAG_NO_PARTIAL_WILDCARDS = 0x4u
        const val BIO_CTRL_PENDING = 10
        const val BIO_C_SET_BUF_MEM_EOF_RETURN = 130
        const val SSL_TLSEXT_ERR_OK = 0
        const val SSL_TLSEXT_ERR_NOACK = 3

        private var osslInited = false
        private val osslInitLock = KNodePlatformLock()

        fun ensureOpenSslInit() {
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

        val fnOpenSslInitSsl: CPointer<CFunction<(ULong, COpaquePointer?) -> Int>> by lazy { sslSym("OPENSSL_init_ssl").reinterpret() }
        val fnTlsClientMethod: CPointer<CFunction<() -> COpaquePointer>> by lazy { sslSym("TLS_client_method").reinterpret() }
        val fnTlsServerMethod: CPointer<CFunction<() -> COpaquePointer>> by lazy { sslSym("TLS_server_method").reinterpret() }
        val fnSslCtxNew: CPointer<CFunction<(COpaquePointer) -> COpaquePointer?>> by lazy { sslSym("SSL_CTX_new").reinterpret() }
        val fnSslCtxFree: CPointer<CFunction<(COpaquePointer) -> Unit>> by lazy { sslSym("SSL_CTX_free").reinterpret() }
        val fnSslCtxCtrl: CPointer<CFunction<(COpaquePointer, Int, Long, COpaquePointer?) -> Long>> by lazy { sslSym("SSL_CTX_ctrl").reinterpret() }
        val fnSslCtxSetOptions: CPointer<CFunction<(COpaquePointer, ULong) -> ULong>>? by lazy { PosixDynamicLibraryLoader.findSymbol(libssl, "SSL_CTX_set_options")?.reinterpret() }
        val fnErrClearError: CPointer<CFunction<() -> Unit>>? by lazy { PosixDynamicLibraryLoader.findSymbol(libcrypto, "ERR_clear_error")?.reinterpret() }
        val fnSslCtxSetVerify: CPointer<CFunction<(COpaquePointer, Int, COpaquePointer?) -> Unit>> by lazy { sslSym("SSL_CTX_set_verify").reinterpret() }
        val fnSslCtxSetDefaultVerifyPaths: CPointer<CFunction<(COpaquePointer) -> Int>> by lazy { sslSym("SSL_CTX_set_default_verify_paths").reinterpret() }
        val fnSslCtxGetCertStore: CPointer<CFunction<(COpaquePointer) -> COpaquePointer?>> by lazy { sslSym("SSL_CTX_get_cert_store").reinterpret() }
        val fnSslCtxUseCertificate: CPointer<CFunction<(COpaquePointer, COpaquePointer) -> Int>> by lazy { sslSym("SSL_CTX_use_certificate").reinterpret() }
        val fnSslCtxUsePrivateKey: CPointer<CFunction<(COpaquePointer, COpaquePointer) -> Int>> by lazy { sslSym("SSL_CTX_use_PrivateKey").reinterpret() }
        val fnSslCtxSetAlpnProtos: CPointer<CFunction<(COpaquePointer, COpaquePointer, UInt) -> Int>> by lazy { sslSym("SSL_CTX_set_alpn_protos").reinterpret() }
        val fnSslCtxSetAlpnSelectCb: CPointer<CFunction<(COpaquePointer, COpaquePointer, COpaquePointer) -> Unit>> by lazy { sslSym("SSL_CTX_set_alpn_select_cb").reinterpret() }

        val fnSslNew: CPointer<CFunction<(COpaquePointer) -> COpaquePointer?>> by lazy { sslSym("SSL_new").reinterpret() }
        val fnSslFree: CPointer<CFunction<(COpaquePointer) -> Unit>> by lazy { sslSym("SSL_free").reinterpret() }
        val fnSslSetFd: CPointer<CFunction<(COpaquePointer, Int) -> Int>> by lazy { sslSym("SSL_set_fd").reinterpret() }
        val fnSslSetBio: CPointer<CFunction<(COpaquePointer, COpaquePointer, COpaquePointer) -> Unit>> by lazy { sslSym("SSL_set_bio").reinterpret() }
        val fnSslSetConnectState: CPointer<CFunction<(COpaquePointer) -> Unit>> by lazy { sslSym("SSL_set_connect_state").reinterpret() }
        val fnSslSetAcceptState: CPointer<CFunction<(COpaquePointer) -> Unit>> by lazy { sslSym("SSL_set_accept_state").reinterpret() }
        val fnSslDoHandshake: CPointer<CFunction<(COpaquePointer) -> Int>> by lazy { sslSym("SSL_do_handshake").reinterpret() }
        val fnSslCtrl: CPointer<CFunction<(COpaquePointer, Int, Long, COpaquePointer?) -> Long>> by lazy { sslSym("SSL_ctrl").reinterpret() }
        val fnSslSet1Host: CPointer<CFunction<(COpaquePointer, CPointer<ByteVar>) -> Int>> by lazy { sslSym("SSL_set1_host").reinterpret() }
        val fnSslSetHostFlags: CPointer<CFunction<(COpaquePointer, UInt) -> Unit>> by lazy { sslSym("SSL_set_hostflags").reinterpret() }
        val fnSslGet0Param: CPointer<CFunction<(COpaquePointer) -> COpaquePointer?>> by lazy { sslSym("SSL_get0_param").reinterpret() }
        val fnX509VerifyParamSet1IpAsc: CPointer<CFunction<(COpaquePointer, CPointer<ByteVar>) -> Int>> by lazy { cryptoSym("X509_VERIFY_PARAM_set1_ip_asc").reinterpret() }
        val fnSslConnect: CPointer<CFunction<(COpaquePointer) -> Int>> by lazy { sslSym("SSL_connect").reinterpret() }
        val fnSslAccept: CPointer<CFunction<(COpaquePointer) -> Int>> by lazy { sslSym("SSL_accept").reinterpret() }
        val fnSslRead: CPointer<CFunction<(COpaquePointer, COpaquePointer, Int) -> Int>> by lazy { sslSym("SSL_read").reinterpret() }
        val fnSslPending: CPointer<CFunction<(COpaquePointer) -> Int>> by lazy { sslSym("SSL_pending").reinterpret() }
        val fnSslWrite: CPointer<CFunction<(COpaquePointer, COpaquePointer, Int) -> Int>> by lazy { sslSym("SSL_write").reinterpret() }
        val fnSslShutdown: CPointer<CFunction<(COpaquePointer) -> Int>> by lazy { sslSym("SSL_shutdown").reinterpret() }
        val fnSslGetError: CPointer<CFunction<(COpaquePointer, Int) -> Int>> by lazy { sslSym("SSL_get_error").reinterpret() }
        val fnSslGetVerifyResult: CPointer<CFunction<(COpaquePointer) -> Long>> by lazy { sslSym("SSL_get_verify_result").reinterpret() }
        val fnSslGetPeerCertificate: CPointer<CFunction<(COpaquePointer) -> COpaquePointer?>> by lazy {
            (PosixDynamicLibraryLoader.findSymbol(libssl, "SSL_get1_peer_certificate")
                ?: sslSym("SSL_get_peer_certificate")).reinterpret()
        }
        val fnSslGet0AlpnSelected: CPointer<CFunction<(COpaquePointer, CPointer<CPointerVar<UByteVar>>, CPointer<UIntVar>) -> Unit>> by lazy { sslSym("SSL_get0_alpn_selected").reinterpret() }
        val fnSslGetVersion: CPointer<CFunction<(COpaquePointer) -> CPointer<ByteVar>?>> by lazy { sslSym("SSL_get_version").reinterpret() }
        val fnSslGetCurrentCipher: CPointer<CFunction<(COpaquePointer) -> COpaquePointer?>> by lazy { sslSym("SSL_get_current_cipher").reinterpret() }
        val fnSslCipherGetName: CPointer<CFunction<(COpaquePointer) -> CPointer<ByteVar>?>> by lazy { sslSym("SSL_CIPHER_get_name").reinterpret() }
        val fnSslGetCiphers: CPointer<CFunction<(COpaquePointer) -> COpaquePointer?>> by lazy { sslSym("SSL_get_ciphers").reinterpret() }
        val fnOpenSslSkNum: CPointer<CFunction<(COpaquePointer) -> Int>> by lazy {
            (PosixDynamicLibraryLoader.findSymbol(libcrypto, "OPENSSL_sk_num") ?: cryptoSym("sk_num")).reinterpret()
        }
        val fnOpenSslSkValue: CPointer<CFunction<(COpaquePointer, Int) -> COpaquePointer?>> by lazy {
            (PosixDynamicLibraryLoader.findSymbol(libcrypto, "OPENSSL_sk_value") ?: cryptoSym("sk_value")).reinterpret()
        }

        val fnD2iX509: CPointer<CFunction<(COpaquePointer?, CPointer<CPointerVar<UByteVar>>, Long) -> COpaquePointer?>> by lazy { cryptoSym("d2i_X509").reinterpret() }
        val fnI2dX509: CPointer<CFunction<(COpaquePointer, CPointer<CPointerVar<UByteVar>>) -> Int>> by lazy { cryptoSym("i2d_X509").reinterpret() }
        val fnX509Free: CPointer<CFunction<(COpaquePointer) -> Unit>> by lazy { cryptoSym("X509_free").reinterpret() }
        val fnX509StoreAddCert: CPointer<CFunction<(COpaquePointer, COpaquePointer) -> Int>> by lazy { cryptoSym("X509_STORE_add_cert").reinterpret() }
        val fnBioNewMemBuf: CPointer<CFunction<(COpaquePointer, Int) -> COpaquePointer?>> by lazy { cryptoSym("BIO_new_mem_buf").reinterpret() }
        val fnBioSMem: CPointer<CFunction<() -> COpaquePointer>> by lazy { cryptoSym("BIO_s_mem").reinterpret() }
        val fnBioNew: CPointer<CFunction<(COpaquePointer) -> COpaquePointer?>> by lazy { cryptoSym("BIO_new").reinterpret() }
        val fnBioRead: CPointer<CFunction<(COpaquePointer, COpaquePointer, Int) -> Int>> by lazy { cryptoSym("BIO_read").reinterpret() }
        val fnBioWrite: CPointer<CFunction<(COpaquePointer, COpaquePointer, Int) -> Int>> by lazy { cryptoSym("BIO_write").reinterpret() }
        val fnBioCtrl: CPointer<CFunction<(COpaquePointer, Int, Long, COpaquePointer?) -> Long>> by lazy { cryptoSym("BIO_ctrl").reinterpret() }
        val fnBioFree: CPointer<CFunction<(COpaquePointer) -> Int>> by lazy { cryptoSym("BIO_free").reinterpret() }
        val fnPemReadBioPrivateKey: CPointer<CFunction<(COpaquePointer, COpaquePointer?, COpaquePointer?, COpaquePointer?) -> COpaquePointer?>> by lazy { cryptoSym("PEM_read_bio_PrivateKey").reinterpret() }
        val fnEvpPkeyFree: CPointer<CFunction<(COpaquePointer) -> Unit>> by lazy { cryptoSym("EVP_PKEY_free").reinterpret() }
        val fnCryptoFree: CPointer<CFunction<(COpaquePointer, CPointer<ByteVar>?, Int) -> Unit>> by lazy { cryptoSym("CRYPTO_free").reinterpret() }

        val alpnSelectCallback = staticCFunction<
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

        private val verifyAllowAllCallback = staticCFunction<Int, COpaquePointer, Int> { _, _ -> 1 }

        fun applyProtocolBounds(ctx: COpaquePointer, minVersion: String?, maxVersion: String?) {
            // Treat abrupt TCP close without TLS close_notify (e.g. peer destroy() after response) as EOF on OpenSSL 3.x.
            fnSslCtxSetOptions?.invoke(ctx, 0x80uL)
            fun parseVersion(v: String?): Long? = when (v) {
                null -> null
                "TLSv1" -> 0x0301L
                "TLSv1.1" -> 0x0302L
                "TLSv1.2" -> 0x0303L
                "TLSv1.3" -> 0x0304L
                else -> throw KNodeException("Unsupported TLS version '$v'", code = "ERR_TLS_INVALID_PROTOCOL_VERSION")
            }
            parseVersion(minVersion)?.let { ver ->
                if (fnSslCtxCtrl(ctx, SSL_CTRL_SET_MIN_PROTO_VERSION, ver, null) <= 0L) {
                    throw KNodeException("Failed to set TLS minVersion '$minVersion'", code = "ERR_TLS_CTX")
                }
            }
            parseVersion(maxVersion)?.let { ver ->
                if (fnSslCtxCtrl(ctx, SSL_CTRL_SET_MAX_PROTO_VERSION, ver, null) <= 0L) {
                    throw KNodeException("Failed to set TLS maxVersion '$maxVersion'", code = "ERR_TLS_CTX")
                }
            }
        }

        fun configureClientVerification(
            ssl: COpaquePointer,
            host: String,
            servername: String?,
            rejectUnauthorized: Boolean
        ) {
            val target = servername?.takeIf { it.isNotEmpty() } ?: host
            if (target.isEmpty()) return
            val numericIp = isIpLiteral(target)
            memScoped {
                val targetCstr = target.cstr.ptr
                if (!numericIp) {
                    fnSslCtrl(ssl, SSL_CTRL_SET_TLSEXT_HOSTNAME.toInt(), 0, targetCstr)
                }
                if (rejectUnauthorized) {
                    if (numericIp) {
                        val param = fnSslGet0Param(ssl)
                            ?: throw KNodeException("SSL_get0_param failed", code = "ERR_TLS_VERIFY")
                        if (fnX509VerifyParamSet1IpAsc(param, targetCstr) != 1) {
                            throw KNodeException("Invalid IP address '$target' for TLS verification", code = "ERR_TLS_VERIFY")
                        }
                    } else {
                        fnSslSetHostFlags(ssl, X509_CHECK_FLAG_NO_PARTIAL_WILDCARDS)
                        if (fnSslSet1Host(ssl, targetCstr) != 1) {
                            throw KNodeException("SSL_set1_host failed for '$target'", code = "ERR_TLS_VERIFY")
                        }
                    }
                }
            }
        }

        fun configureServerVerify(ctx: COpaquePointer, options: KNodeTlsOptions) {
            if (!options.requestCert) {
                fnSslCtxSetVerify(ctx, SSL_VERIFY_NONE, null)
                return
            }
            if (options.rejectUnauthorized) {
                fnSslCtxSetVerify(ctx, SSL_VERIFY_PEER or SSL_VERIFY_FAIL_IF_NO_PEER_CERT, null)
            } else {
                fnSslCtxSetVerify(ctx, SSL_VERIFY_PEER, verifyAllowAllCallback)
            }
        }

        fun evaluateServerPeerCert(ssl: COpaquePointer, requestCert: Boolean): Pair<Boolean, String?> {
            if (!requestCert) return true to null
            val peer = fnSslGetPeerCertificate(ssl) ?: return false to "ERR_TLS_CERT_MISSING"
            fnX509Free(peer)
            val vr = fnSslGetVerifyResult(ssl)
            return if (vr == 0L) true to null else false to "X509_VERIFY_$vr"
        }

        private fun isIpLiteral(host: String): Boolean {
            if (':' in host) return true
            val parts = host.split('.')
            if (parts.size != 4) return false
            return parts.all { p -> p.toIntOrNull()?.let { it in 0..255 } == true }
        }

        private operator fun CPointer<UByteVar>.plus(offset: Int): CPointer<UByteVar>? =
            kotlinx.cinterop.interpretCPointer<UByteVar>(rawValue + offset.toLong())

        fun configureCustomCa(ctx: COpaquePointer, caBuffers: List<com.nexustools.knode.buffer.KNodeBuffer>) {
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

        fun configureClientCertAndKey(
            ctx: COpaquePointer,
            cert: com.nexustools.knode.buffer.KNodeBuffer?,
            key: com.nexustools.knode.buffer.KNodeBuffer?
        ) {
            if (cert == null || key == null) return
            loadCertAndKeyIntoCtx(ctx, cert, key)
        }

        fun loadServerCredentials(ctx: COpaquePointer, options: KNodeTlsOptions) {
            val certBuf = options.cert ?: throw KNodeException("tls.createServer requires a certificate", code = "ERR_TLS_CERT_MISSING")
            val keyBuf = options.key ?: throw KNodeException("tls.createServer requires a private key", code = "ERR_TLS_KEY_MISSING")
            loadCertAndKeyIntoCtx(ctx, certBuf, keyBuf)
        }

        private fun loadCertAndKeyIntoCtx(
            ctx: COpaquePointer,
            certBuf: com.nexustools.knode.buffer.KNodeBuffer,
            keyBuf: com.nexustools.knode.buffer.KNodeBuffer
        ) {
            try {
                val certs = PemCertParser.extractPemBlocks(certBuf.toByteArray(), "CERTIFICATE")
                if (certs.isEmpty()) throw KNodeException("No X.509 certificate found in PEM", code = "ERR_TLS_CERT_MISSING")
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
            } finally {
                fnErrClearError?.invoke()
            }
        }

        private fun parseX509Der(der: ByteArray): COpaquePointer? = memScoped {
            try {
                der.usePinned { pin ->
                    val pVar = alloc<CPointerVar<UByteVar>>()
                    pVar.value = pin.addressOf(0).reinterpret()
                    fnD2iX509(null, pVar.ptr, der.size.toLong())
                }
            } finally {
                fnErrClearError?.invoke()
            }
        }

        fun encodeAlpnWire(protocols: List<String>): ByteArray {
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

        private fun setSocketTimeout(fd: Int, timeoutMs: Long) = memScoped {
            val tv = alloc<timeval>()
            val clamped = timeoutMs.coerceAtLeast(0L)
            tv.tv_sec = (clamped / 1000L).convert()
            tv.tv_usec = ((clamped % 1000L) * 1000L).convert()
            setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, tv.ptr, sizeOf<timeval>().convert())
            setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, tv.ptr, sizeOf<timeval>().convert())
        }

        private fun connectTcp(host: String, port: Int, timeoutMs: Long): Int = memScoped {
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
                        if (timeoutMs > 0L) setSocketTimeout(s, timeoutMs)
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
