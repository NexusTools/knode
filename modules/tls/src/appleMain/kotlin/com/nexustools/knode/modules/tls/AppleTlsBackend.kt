@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.tls

import com.nexustools.knode.apple.AppleDynamicLibraryLoader
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.model.KNodeTlsPeerCertificate
import com.nexustools.knode.modules.crypto.KNodeCrypto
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
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.asStableRef
import kotlinx.cinterop.convert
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
import platform.CoreFoundation.CFArrayCreate
import platform.CoreFoundation.CFArrayGetCount
import platform.CoreFoundation.CFArrayGetValueAtIndex
import platform.CoreFoundation.CFArrayRef
import platform.CoreFoundation.CFArrayRefVar
import platform.CoreFoundation.CFDataCreate
import platform.CoreFoundation.CFDataGetBytePtr
import platform.CoreFoundation.CFDataGetLength
import platform.CoreFoundation.CFDictionaryCreate
import platform.CoreFoundation.CFDictionaryGetValue
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFErrorRefVar
import kotlinx.cinterop.BooleanVar
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFRetain
import platform.CoreFoundation.CFStringCreateWithCString
import platform.CoreFoundation.CFStringGetCString
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.CFTypeRef
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFAllocatorDefault
import platform.CoreFoundation.kCFStringEncodingUTF8
import platform.CoreFoundation.kCFTypeArrayCallBacks
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Security.SSLClose
import platform.Security.SSLConnectionType
import platform.Security.SSLContextRef
import platform.Security.SSLCopyALPNProtocols
import platform.Security.SSLCopyPeerTrust
import platform.Security.SSLCreateContext
import platform.Security.SSLGetNegotiatedCipher
import platform.Security.SSLGetNegotiatedProtocolVersion
import platform.Security.SSLHandshake
import platform.Security.SSLProtocol
import platform.Security.SSLProtocolSide
import platform.Security.SSLProtocolVar
import platform.Security.SSLRead
import platform.Security.SSLSetALPNProtocols
import platform.Security.SSLSetCertificate
import platform.Security.SSLSetConnection
import platform.Security.SSLSetIOFuncs
import platform.Security.SSLSetPeerDomainName
import platform.Security.SSLSetSessionOption
import platform.Security.SSLWrite
import platform.Security.SSLCipherSuiteVar
import platform.Security.SecCertificateCopyData
import platform.Security.SecCertificateCreateWithData
import platform.Security.SecPKCS12Import
import platform.Security.SecTrustCopyCertificateChain
import platform.Security.SecTrustEvaluateWithError
import platform.Security.SecTrustRefVar
import platform.Security.SecTrustSetAnchorCertificates
import platform.Security.SecTrustSetAnchorCertificatesOnly
import platform.Security.errSSLClosedGraceful
import platform.Security.errSSLClosedNoNotify
import platform.Security.errSSLServerAuthCompleted
import platform.Security.errSSLWouldBlock
import platform.Security.kSSLSessionOptionBreakOnServerAuth
import platform.Security.kSecImportExportPassphrase
import platform.Security.kSecImportItemIdentity
import platform.darwin.OSStatus
import platform.posix.AF_INET
import platform.posix.AF_INET6
import platform.posix.AF_UNSPEC
import platform.posix.AI_PASSIVE
import platform.posix.EAGAIN
import platform.posix.ECONNRESET
import platform.posix.EINTR
import platform.posix.EWOULDBLOCK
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
import platform.posix.recv
import platform.posix.send
import platform.posix.setsockopt
import platform.posix.shutdown
import platform.posix.size_t
import platform.posix.size_tVar
import platform.posix.sockaddr
import platform.posix.sockaddr_storage
import platform.posix.socket
import platform.posix.socklen_tVar
import platform.posix.strerror

internal class AppleTlsBackend : TlsPlatformBackend {
    override fun connectTls(options: KNodeTlsConnectOptions): TlsTransportConnection {
        val fd = connectTcp(options.host, options.port)
        val connRef = StableRef.create(SocketBox(fd))
        var ctx: SSLContextRef? = null
        var ownershipTransferred = false
        try {
            ctx = SSLCreateContext(kCFAllocatorDefault, SSLProtocolSide.kSSLClientSide, SSLConnectionType.kSSLStreamType)
                ?: throw KNodeException("SSLCreateContext(client) failed", code = "ERR_TLS_CTX")
            SSLSetIOFuncs(ctx, sslReadFunc, sslWriteFunc)
            SSLSetConnection(ctx, connRef.asCPointer())
            val sni = options.servername ?: options.host
            SSLSetPeerDomainName(ctx, sni, sni.encodeToByteArray().size.convert())
            SSLSetSessionOption(ctx, kSSLSessionOptionBreakOnServerAuth, true)
            if (options.alpnProtocols.isNotEmpty()) {
                setAlpnList(ctx, options.alpnProtocols)
            }

            var peerAuthorized = true
            var authErr: String? = null
            var peerCertDer: ByteArray? = null

            while (true) {
                val st = SSLHandshake(ctx)
                if (st == 0) break
                if (st == errSSLWouldBlock) continue
                if (st == errSSLServerAuthCompleted) {
                    val trustRes = evaluateServerTrust(ctx, options.ca, options.rejectUnauthorized)
                    peerAuthorized = trustRes.authorized
                    authErr = trustRes.error
                    peerCertDer = trustRes.leafDer
                    if (options.rejectUnauthorized && !peerAuthorized) {
                        throw KNodeException("TLS verification failed: $authErr", code = "DEPTH_ZERO_SELF_SIGNED_CERT")
                    }
                    continue
                }
                throw KNodeException("SecureTransport client handshake failed (OSStatus=$st)", code = "ERR_TLS_HANDSHAKE")
            }

            if (peerCertDer == null) {
                peerCertDer = copyLeafCertFromContext(ctx)
            }
            ownershipTransferred = true
            return AppleTlsConnection(fd, ctx, connRef, peerCertDer, peerAuthorized, authErr)
        } finally {
            if (!ownershipTransferred) {
                ctx?.let { CFRelease(it) }
                connRef.dispose()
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
        val certArray = buildServerIdentityArray(tlsOptions)
        var fd = -1
        try {
            fd = bindAndListen(host, port, backlog, exclusive, ipv6Only)
            val bound = querySocketAddress(fd) ?: KNodeSocketAddress(host, "IPv4", port)
            return AppleTlsListener(fd, bound, tlsOptions, certArray)
        } catch (err: Throwable) {
            if (fd >= 0) close(fd)
            CFRelease(certArray)
            throw err
        }
    }

    override fun getCiphers(): List<String> = listOf(
        "TLS_AES_256_GCM_SHA384",
        "TLS_AES_128_GCM_SHA256",
        "TLS_CHACHA20_POLY1305_SHA256",
        "ECDHE-RSA-AES256-GCM-SHA384",
        "ECDHE-RSA-AES128-GCM-SHA256"
    )

    private class AppleTlsListener(
        private val listenFd: Int,
        override val boundAddress: KNodeSocketAddress,
        private val tlsOptions: KNodeTlsOptions,
        private val serverIdentityArray: CFArrayRef
    ) : TlsTransportListener {
        private val closeLock = KNodePlatformLock()
        private var closed = false

        override fun acceptNext(): TlsTransportConnection? {
            while (!closeLock.withLock { closed }) {
                val clientFd = accept(listenFd, null, null)
                if (clientFd < 0) {
                    if (closeLock.withLock { closed }) return null
                    throw posixError("accept", posix_errno())
                }
                val connRef = StableRef.create(SocketBox(clientFd))
                var ctx: SSLContextRef? = null
                var ok = false
                try {
                    ctx = SSLCreateContext(kCFAllocatorDefault, SSLProtocolSide.kSSLServerSide, SSLConnectionType.kSSLStreamType)
                        ?: throw KNodeException("SSLCreateContext(server) failed", code = "ERR_TLS_CTX")
                    SSLSetIOFuncs(ctx, sslReadFunc, sslWriteFunc)
                    SSLSetConnection(ctx, connRef.asCPointer())
                    val setSt = SSLSetCertificate(ctx, serverIdentityArray)
                    if (setSt != 0) {
                        throw KNodeException("SSLSetCertificate failed (OSStatus=$setSt)", code = "ERR_TLS_CERT")
                    }
                    if (tlsOptions.alpnProtocols.isNotEmpty()) {
                        setAlpnList(ctx, tlsOptions.alpnProtocols)
                    }
                    while (true) {
                        val st = SSLHandshake(ctx)
                        if (st == 0) break
                        if (st == errSSLWouldBlock) continue
                        throw TlsClientHandshakeException(
                            KNodeException("SecureTransport server handshake failed (OSStatus=$st)", code = "ERR_TLS_HANDSHAKE")
                        )
                    }
                    ok = true
                    return AppleTlsConnection(clientFd, ctx, connRef, peerCertDer = null, authorized = true, authorizationError = null)
                } finally {
                    if (!ok) {
                        ctx?.let { CFRelease(it) }
                        connRef.dispose()
                        close(clientFd)
                    }
                }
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
                CFRelease(serverIdentityArray)
            }
        }
    }

    private class AppleTlsConnection(
        private val fd: Int,
        private val ctx: SSLContextRef,
        private val connRef: StableRef<SocketBox>,
        private val peerCertDer: ByteArray?,
        override val authorized: Boolean,
        override val authorizationError: String?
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
                val arrVar = alloc<CFArrayRefVar>()
                val rc = SSLCopyALPNProtocols(ctx, arrVar.ptr)
                val arr = arrVar.value ?: return null
                try {
                    if (rc != 0 || CFArrayGetCount(arr) <= 0L) return null
                    val strRef: CFStringRef = CFArrayGetValueAtIndex(arr, 0)?.reinterpret() ?: return null
                    val cBuf = allocArray<ByteVar>(256)
                    if (CFStringGetCString(strRef, cBuf, 256L, kCFStringEncodingUTF8)) cBuf.toKString() else null
                } finally {
                    CFRelease(arr)
                }
            }

        override val protocol: String?
            get() = memScoped {
                val protoVar = alloc<SSLProtocolVar>()
                if (SSLGetNegotiatedProtocolVersion(ctx, protoVar.ptr) != 0) return null
                when (protoVar.value.toString()) {
                    "10", "kTLSProtocol13", "kSSLProtocolTLS13" -> "TLSv1.3"
                    "8", "kTLSProtocol12", "kSSLProtocolTLS12" -> "TLSv1.2"
                    "7", "kTLSProtocol11", "kSSLProtocolTLS11" -> "TLSv1.1"
                    "4", "kTLSProtocol1", "kSSLProtocolTLS1" -> "TLSv1"
                    else -> "TLSv1.2"
                }
            }

        override val cipherName: String?
            get() = appleReadNegotiatedCipherCode(ctx)?.let { code ->
                "CIPHER_0x${code.toString(16).uppercase()}"
            }

        override fun getPeerCertificate(detailed: Boolean): KNodeTlsPeerCertificate? {
            val der = peerCertDer ?: return null
            return PemCertParser.decodePeerCertificateDer(der, detailed)
        }

        override fun readChunk(maxBytes: Int): ByteArray? = memScoped {
            if (maxBytes <= 0) return ByteArray(0)
            val buf = ByteArray(maxBytes)
            val processedVar = alloc<size_tVar>()
            val status = buf.usePinned { pin ->
                SSLRead(ctx, pin.addressOf(0), maxBytes.convert(), processedVar.ptr)
            }
            val n = processedVar.value.toInt()
            if (n > 0) return buf.copyOf(n)
            if (status == errSSLClosedGraceful || status == errSSLClosedNoNotify || status == 0) {
                return null
            }
            if (closeLock.withLock { closed }) return null
            throw KNodeException("SSLRead failed (OSStatus=$status)", code = "ERR_TLS_READ")
        }

        override fun writeBytes(data: ByteArray) {
            if (data.isEmpty()) return
            memScoped {
                val processedVar = alloc<size_tVar>()
                var off = 0
                data.usePinned { pin ->
                    while (off < data.size) {
                        val status = SSLWrite(ctx, pin.addressOf(off), (data.size - off).convert(), processedVar.ptr)
                        val sent = processedVar.value.toInt()
                        if (sent > 0) {
                            off += sent
                        } else if (status != errSSLWouldBlock) {
                            throw KNodeException("SSLWrite failed (OSStatus=$status)", code = "ERR_TLS_WRITE")
                        }
                    }
                }
            }
        }

        override fun shutdownWrite(): Boolean {
            if (!closeLock.withLock { closed }) {
                SSLClose(ctx)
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
                SSLClose(ctx)
                shutdown(fd, SHUT_RDWR)
                close(fd)
                CFRelease(ctx)
                connRef.dispose()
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

    private class SocketBox(val fd: Int)
    private data class TrustResult(val authorized: Boolean, val error: String?, val leafDer: ByteArray?)

    private companion object {
        private val sslReadFunc = staticCFunction<COpaquePointer?, COpaquePointer?, CPointer<size_tVar>?, OSStatus> { conn, data, lenPtr ->
            val box = conn?.asStableRef<SocketBox>()?.get() ?: return@staticCFunction -50
            val outPtr = data ?: return@staticCFunction -50
            val sizePtr = lenPtr ?: return@staticCFunction -50
            val requested = sizePtr.pointed.value.toInt()
            if (requested == 0) return@staticCFunction 0
            var totalRead = 0
            while (totalRead < requested) {
                val chunk = recv(box.fd, outPtr.plusBytes(totalRead), (requested - totalRead).convert(), 0).toInt()
                if (chunk > 0) {
                    totalRead += chunk
                } else if (chunk == 0) {
                    sizePtr.pointed.value = totalRead.convert()
                    return@staticCFunction errSSLClosedGraceful
                } else {
                    val err = posix_errno()
                    if (err == EINTR) continue
                    if (err == EAGAIN || err == EWOULDBLOCK) {
                        sizePtr.pointed.value = totalRead.convert()
                        return@staticCFunction errSSLWouldBlock
                    }
                    if (err == ECONNRESET) {
                        sizePtr.pointed.value = totalRead.convert()
                        return@staticCFunction errSSLClosedNoNotify
                    }
                    sizePtr.pointed.value = totalRead.convert()
                    return@staticCFunction -36
                }
            }
            sizePtr.pointed.value = totalRead.convert()
            0
        }

        private val sslWriteFunc = staticCFunction<COpaquePointer?, COpaquePointer?, CPointer<size_tVar>?, OSStatus> { conn, data, lenPtr ->
            val box = conn?.asStableRef<SocketBox>()?.get() ?: return@staticCFunction -50
            val inPtr = data ?: return@staticCFunction -50
            val sizePtr = lenPtr ?: return@staticCFunction -50
            val toWrite = sizePtr.pointed.value.toInt()
            if (toWrite == 0) return@staticCFunction 0
            var totalWritten = 0
            while (totalWritten < toWrite) {
                val sent = send(box.fd, inPtr.plusBytes(totalWritten), (toWrite - totalWritten).convert(), 0).toInt()
                if (sent > 0) {
                    totalWritten += sent
                } else {
                    val err = posix_errno()
                    if (err == EINTR) continue
                    if (err == EAGAIN || err == EWOULDBLOCK) {
                        sizePtr.pointed.value = totalWritten.convert()
                        return@staticCFunction errSSLWouldBlock
                    }
                    sizePtr.pointed.value = totalWritten.convert()
                    return@staticCFunction -36
                }
            }
            sizePtr.pointed.value = totalWritten.convert()
            0
        }

        private fun COpaquePointer.plusBytes(offset: Int): COpaquePointer? =
            kotlinx.cinterop.interpretCPointer<ByteVar>(rawValue + offset.toLong())

        private fun setAlpnList(ctx: SSLContextRef, protocols: List<String>) = memScoped {
            val refs = ArrayList<CFStringRef>(protocols.size)
            for (p in protocols) {
                val s = CFStringCreateWithCString(kCFAllocatorDefault, p, kCFStringEncodingUTF8) ?: continue
                refs.add(s)
            }
            if (refs.isEmpty()) return@memScoped
            try {
                val arrPtr = allocArray<COpaquePointerVar>(refs.size)
                for (i in refs.indices) arrPtr[i] = refs[i]
                val cfArr = CFArrayCreate(kCFAllocatorDefault, arrPtr.reinterpret(), refs.size.convert(), kCFTypeArrayCallBacks.ptr)
                if (cfArr != null) {
                    try {
                        SSLSetALPNProtocols(ctx, cfArr)
                    } finally {
                        CFRelease(cfArr)
                    }
                }
            } finally {
                for (r in refs) CFRelease(r)
            }
        }

        private fun evaluateServerTrust(
            ctx: SSLContextRef,
            customCa: List<KNodeBuffer>,
            rejectUnauthorized: Boolean
        ): TrustResult = memScoped {
            val trustVar = alloc<SecTrustRefVar>()
            if (SSLCopyPeerTrust(ctx, trustVar.ptr) != 0) {
                return TrustResult(false, "UNABLE_TO_VERIFY_LEAF_SIGNATURE", null)
            }
            val trust = trustVar.value ?: return TrustResult(false, "UNABLE_TO_VERIFY_LEAF_SIGNATURE", null)
            try {
                val leafDer = extractLeafDerFromTrust(trust)
                if (customCa.isNotEmpty()) {
                    val certRefs = ArrayList<platform.Security.SecCertificateRef>()
                    for (buf in customCa) {
                        for (der in PemCertParser.extractPemBlocks(buf.toByteArray(), "CERTIFICATE")) {
                            val cfData = der.usePinned { dPin ->
                                CFDataCreate(kCFAllocatorDefault, dPin.addressOf(0).reinterpret(), der.size.convert())
                            } ?: continue
                            val certRef = SecCertificateCreateWithData(kCFAllocatorDefault, cfData)
                            CFRelease(cfData)
                            if (certRef != null) certRefs.add(certRef)
                        }
                    }
                    if (certRefs.isNotEmpty()) {
                        try {
                            val arrPtr = allocArray<COpaquePointerVar>(certRefs.size)
                            for (i in certRefs.indices) arrPtr[i] = certRefs[i]
                            val cfArr = CFArrayCreate(kCFAllocatorDefault, arrPtr.reinterpret(), certRefs.size.convert(), kCFTypeArrayCallBacks.ptr)
                            if (cfArr != null) {
                                SecTrustSetAnchorCertificates(trust, cfArr)
                                SecTrustSetAnchorCertificatesOnly(trust, true)
                                CFRelease(cfArr)
                            }
                        } finally {
                            for (c in certRefs) CFRelease(c)
                        }
                    }
                }

                val errVar = alloc<CFErrorRefVar>()
                val ok = SecTrustEvaluateWithError(trust, errVar.ptr)
                errVar.value?.let { CFRelease(it) }
                if (ok) {
                    TrustResult(true, null, leafDer)
                } else {
                    TrustResult(!rejectUnauthorized && false, "UNABLE_TO_VERIFY_LEAF_SIGNATURE", leafDer)
                }
            } finally {
                CFRelease(trust)
            }
        }

        private fun copyLeafCertFromContext(ctx: SSLContextRef): ByteArray? = memScoped {
            val trustVar = alloc<SecTrustRefVar>()
            if (SSLCopyPeerTrust(ctx, trustVar.ptr) != 0) return null
            val trust = trustVar.value ?: return null
            try {
                extractLeafDerFromTrust(trust)
            } finally {
                CFRelease(trust)
            }
        }

        private fun extractLeafDerFromTrust(trust: platform.Security.SecTrustRef): ByteArray? {
            val chain = SecTrustCopyCertificateChain(trust) ?: return null
            try {
                if (CFArrayGetCount(chain) <= 0L) return null
                val certRef: platform.Security.SecCertificateRef = CFArrayGetValueAtIndex(chain, 0)?.reinterpret() ?: return null
                val data = SecCertificateCopyData(certRef) ?: return null
                try {
                    val len = CFDataGetLength(data).toInt()
                    val ptr = CFDataGetBytePtr(data) ?: return null
                    return ByteArray(len) { ptr[it].toByte() }
                } finally {
                    CFRelease(data)
                }
            } finally {
                CFRelease(chain)
            }
        }

        private fun buildServerIdentityArray(options: KNodeTlsOptions): CFArrayRef = memScoped {
            val certBuf = options.cert ?: throw KNodeException("tls.createServer requires a certificate", code = "ERR_TLS_CERT_MISSING")
            val certDers = PemCertParser.extractPemBlocks(certBuf.toByteArray(), "CERTIFICATE")
            if (certDers.isEmpty()) throw KNodeException("tls.createServer requires a certificate", code = "ERR_TLS_CERT_MISSING")
            val keyBuf = options.key ?: throw KNodeException("tls.createServer requires a private key", code = "ERR_TLS_KEY_MISSING")
            val (_, keyDer) = PemCertParser.extractPrivateKeyDer(keyBuf.toByteArray())
                ?: throw KNodeException("Invalid private key PEM/DER", code = "ERR_TLS_KEY_INVALID")

            val password = ""
            val p12Bytes = buildPbes2Pkcs12(certDers[0], keyDer, password)
            val p12Data = p12Bytes.usePinned { pPin ->
                CFDataCreate(kCFAllocatorDefault, pPin.addressOf(0).reinterpret(), p12Bytes.size.convert())
            } ?: throw KNodeException("CFDataCreate(p12) failed", code = "ERR_TLS_CERT")

            val passCf = CFStringCreateWithCString(kCFAllocatorDefault, password, kCFStringEncodingUTF8)
                ?: throw KNodeException("CFStringCreate failed", code = "ERR_TLS_CERT")
            val kArr = allocArray<COpaquePointerVar>(1)
            val vArr = allocArray<COpaquePointerVar>(1)
            kArr[0] = kSecImportExportPassphrase
            vArr[0] = passCf
            val optDict = CFDictionaryCreate(
                kCFAllocatorDefault,
                kArr.reinterpret(),
                vArr.reinterpret(),
                1L,
                kCFTypeDictionaryKeyCallBacks.ptr,
                kCFTypeDictionaryValueCallBacks.ptr
            )
            CFRelease(passCf)
            if (optDict == null) {
                CFRelease(p12Data)
                throw KNodeException("CFDictionaryCreate failed", code = "ERR_TLS_CERT")
            }

            val itemsVar = alloc<CFArrayRefVar>()
            val rc = SecPKCS12Import(p12Data, optDict, itemsVar.ptr)
            CFRelease(optDict)
            CFRelease(p12Data)
            if (rc != 0) throw KNodeException("SecPKCS12Import failed (OSStatus=$rc)", code = "ERR_TLS_CERT")
            val items = itemsVar.value ?: throw KNodeException("SecPKCS12Import returned empty items", code = "ERR_TLS_CERT")
            try {
                if (CFArrayGetCount(items) <= 0L) throw KNodeException("No identity in imported PKCS12", code = "ERR_TLS_CERT")
                val dict: CFDictionaryRef = CFArrayGetValueAtIndex(items, 0)?.reinterpret()
                    ?: throw KNodeException("Missing PKCS12 item dictionary", code = "ERR_TLS_CERT")
                val identity = CFDictionaryGetValue(dict, kSecImportItemIdentity)
                    ?: throw KNodeException("Missing kSecImportItemIdentity", code = "ERR_TLS_CERT")
                CFRetain(identity)

                val outRefs = ArrayList<CFTypeRef>(certDers.size)
                outRefs.add(identity)
                for (i in 1 until certDers.size) {
                    val d = certDers[i]
                    val cfD = d.usePinned { dPin -> CFDataCreate(kCFAllocatorDefault, dPin.addressOf(0).reinterpret(), d.size.convert()) }
                    if (cfD != null) {
                        val cRef = SecCertificateCreateWithData(kCFAllocatorDefault, cfD)
                        CFRelease(cfD)
                        if (cRef != null) outRefs.add(cRef)
                    }
                }
                val outPtr = allocArray<COpaquePointerVar>(outRefs.size)
                for (i in outRefs.indices) outPtr[i] = outRefs[i]
                val resArr = CFArrayCreate(kCFAllocatorDefault, outPtr.reinterpret(), outRefs.size.convert(), kCFTypeArrayCallBacks.ptr)
                for (r in outRefs) CFRelease(r)
                resArr ?: throw KNodeException("CFArrayCreate failed", code = "ERR_TLS_CERT")
            } finally {
                CFRelease(items)
            }
        }

        private fun buildPbes2Pkcs12(certDer: ByteArray, pkcs8Der: ByteArray, password: String): ByteArray {
            val kdfSalt = KNodeCrypto.randomBytes(16).toByteArray()
            val iv = KNodeCrypto.randomBytes(16).toByteArray()
            val iter = 2048
            val passBytes = password.encodeToByteArray()
            val key = KNodeCrypto.pbkdf2Sync(KNodeBuffer.wrap(passBytes), KNodeBuffer.wrap(kdfSalt), iter, 16, "sha256").toByteArray()

            val cipher = KNodeCrypto.createCipheriv("aes-128-cbc", KNodeBuffer.wrap(key), KNodeBuffer.wrap(iv))
            val encKey = KNodeBuffer.concat(listOf(cipher.update(KNodeBuffer.wrap(pkcs8Der)), cipher.final())).toByteArray()

            val oidPkcs7Data = tlv(0x06, byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x07, 0x01))
            val oidCertBag = tlv(0x06, byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x0C, 0x0A, 0x01, 0x03))
            val oidX509Cert = tlv(0x06, byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x09, 0x16, 0x01))
            val oidShroudedKeyBag = tlv(0x06, byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x0C, 0x0A, 0x01, 0x02))
            val oidPbes2 = tlv(0x06, byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x05, 0x0D))
            val oidPbkdf2 = tlv(0x06, byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x05, 0x0C))
            val oidHmacSha256 = tlv(0x06, byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x02, 0x09))
            val oidAes128Cbc = tlv(0x06, byteArrayOf(0x60, 0x86.toByte(), 0x48, 0x01, 0x65, 0x03, 0x04, 0x01, 0x02))
            val oidLocalKeyId = tlv(0x06, byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x09, 0x15))
            val oidSha256 = tlv(0x06, byteArrayOf(0x60, 0x86.toByte(), 0x48, 0x01, 0x65, 0x03, 0x04, 0x02, 0x01))

            val keyIdVal = tlv(0x31, tlv(0x04, byteArrayOf(1, 2, 3, 4)))
            val localKeyAttr = tlv(0x31, tlv(0x30, oidLocalKeyId + keyIdVal))

            val certValue = tlv(0x30, oidX509Cert + tlv(0xA0, tlv(0x04, certDer)))
            val certSafeBag = tlv(0x30, oidCertBag + tlv(0xA0, certValue) + localKeyAttr)
            val certSafeContents = tlv(0x30, certSafeBag)
            val certContentInfo = tlv(0x30, oidPkcs7Data + tlv(0xA0, tlv(0x04, certSafeContents)))

            val prfAlg = tlv(0x30, oidHmacSha256 + byteArrayOf(0x05, 0x00))
            val pbkdf2Params = tlv(0x30, tlv(0x04, kdfSalt) + encodeInt(iter) + prfAlg)
            val kdfAlg = tlv(0x30, oidPbkdf2 + pbkdf2Params)
            val encAlg = tlv(0x30, oidAes128Cbc + tlv(0x04, iv))
            val pbes2Alg = tlv(0x30, oidPbes2 + tlv(0x30, kdfAlg + encAlg))
            val shroudedBagVal = tlv(0x30, pbes2Alg + tlv(0x04, encKey))
            val keySafeBag = tlv(0x30, oidShroudedKeyBag + tlv(0xA0, shroudedBagVal) + localKeyAttr)
            val keySafeContents = tlv(0x30, keySafeBag)
            val keyContentInfo = tlv(0x30, oidPkcs7Data + tlv(0xA0, tlv(0x04, keySafeContents)))

            val authSafeInner = tlv(0x30, certContentInfo + keyContentInfo)
            val authSafe = tlv(0x30, oidPkcs7Data + tlv(0xA0, tlv(0x04, authSafeInner)))

            val macSalt = KNodeCrypto.randomBytes(16).toByteArray()
            val macKey = pkcs12KdfSha256(password, macSalt, iter, 3, 32)
            val macDigest = KNodeCrypto.createHmac("sha256", KNodeBuffer.wrap(macKey)).update(KNodeBuffer.wrap(authSafeInner)).digest().toByteArray()
            val digestInfo = tlv(0x30, tlv(0x30, oidSha256 + byteArrayOf(0x05, 0x00)) + tlv(0x04, macDigest))
            val macData = tlv(0x30, digestInfo + tlv(0x04, macSalt) + encodeInt(iter))

            return tlv(0x30, byteArrayOf(0x02, 0x01, 0x03) + authSafe + macData)
        }

        private fun pkcs12KdfSha256(password: String, salt: ByteArray, iterations: Int, id: Int, outLen: Int): ByteArray {
            val u = 32
            val v = 64
            val d = ByteArray(v) { id.toByte() }
            val bmp = ByteArray((password.length + 1) * 2)
            for (i in password.indices) {
                val c = password[i].code
                bmp[i * 2] = ((c ushr 8) and 0xFF).toByte()
                bmp[i * 2 + 1] = (c and 0xFF).toByte()
            }
            val sLen = v * ((salt.size + v - 1) / v)
            val pLen = v * ((bmp.size + v - 1) / v)
            val sBuf = ByteArray(sLen) { if (salt.isEmpty()) 0 else salt[it % salt.size] }
            val pBuf = ByteArray(pLen) { bmp[it % bmp.size] }
            val iBuf = ByteArray(sLen + pLen)
            sBuf.copyInto(iBuf, 0)
            pBuf.copyInto(iBuf, sLen)

            val out = ByteArray(outLen)
            var outPos = 0
            while (outPos < outLen) {
                var a = KNodeCrypto.createHash("sha256").update(KNodeBuffer.wrap(d + iBuf)).digest().toByteArray()
                for (r in 1 until iterations) {
                    a = KNodeCrypto.createHash("sha256").update(KNodeBuffer.wrap(a)).digest().toByteArray()
                }
                val take = minOf(u, outLen - outPos)
                a.copyInto(out, outPos, 0, take)
                outPos += take
                if (outPos >= outLen) break
                val b = ByteArray(v) { a[it % a.size] }
                val bIntAdd = ByteArray(v)
                b.copyInto(bIntAdd)
                var off = 0
                while (off < iBuf.size) {
                    var carry = 1
                    for (j in v - 1 downTo 0) {
                        val sum = (iBuf[off + j].toInt() and 0xFF) + (bIntAdd[j].toInt() and 0xFF) + carry
                        iBuf[off + j] = (sum and 0xFF).toByte()
                        carry = sum ushr 8
                    }
                    off += v
                }
            }
            return out
        }

        private fun tlv(tag: Int, content: ByteArray): ByteArray {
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

        private fun encodeInt(v: Int): ByteArray = when {
            v < 0x80 -> tlv(0x02, byteArrayOf(v.toByte()))
            v < 0x8000 -> tlv(0x02, byteArrayOf((v ushr 8).toByte(), v.toByte()))
            else -> tlv(0x02, byteArrayOf((v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte()))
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
                throw posixError("connect", lastErr)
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
                throw posixError("socket", posix_errno())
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
                    throw posixError("bind", posix_errno())
                }
                if (listen(s, backlog.coerceAtLeast(1)) != 0) {
                    throw posixError("listen", posix_errno())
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

        private fun posixError(syscall: String, err: Int): KNodeSystemException {
            val msg = strerror(err)?.toKString() ?: "POSIX errno $err"
            val code = when (err) {
                2 -> "ENOENT"
                13 -> "EACCES"
                48 -> "EADDRINUSE"
                49 -> "EADDRNOTAVAIL"
                61 -> "ECONNREFUSED"
                else -> "POSIX_$err"
            }
            return KNodeSystemException(code, -err, syscall, message = "$code: $msg, $syscall")
        }
    }
}
