@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.tls

import com.nexustools.knode.desktop.windows.Win32DynamicLibraryLoader
import com.nexustools.knode.desktop.windows.Win32ErrorTranslator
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
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pin
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toCValues
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.cinterop.wcstr
import platform.posix.AF_INET6
import platform.posix.INVALID_SOCKET
import platform.posix.SOCKET
import platform.posix.WSADATA
import platform.posix.sockaddr
import platform.posix.sockaddr_storage
import platform.windows.ADDRINFOA
import platform.windows.AF_INET
import platform.windows.AF_UNSPEC
import platform.windows.AI_PASSIVE
import platform.windows.IPPROTO_TCP
import platform.windows.NI_NUMERICHOST
import platform.windows.NI_NUMERICSERV
import platform.windows.SOCK_STREAM
import platform.windows.SOL_SOCKET
import platform.windows.SO_KEEPALIVE
import platform.windows.SO_REUSEADDR
import platform.windows.WSAGetLastError
import platform.windows.WSAStartup
import platform.windows.accept
import platform.windows.bind
import platform.windows.closesocket
import platform.windows.connect
import platform.windows.freeaddrinfo
import platform.windows.getaddrinfo
import platform.windows.getnameinfo
import platform.windows.getpeername
import platform.windows.getsockname
import platform.windows.listen
import platform.windows.recv
import platform.windows.send
import platform.windows.setsockopt
import platform.windows.shutdown
import platform.windows.socket

internal class Win32TlsBackend : TlsPlatformBackend {
    init {
        ensureWsaInitialized()
    }

    override fun connectTls(options: KNodeTlsConnectOptions): TlsTransportConnection {
        val sock = connectTcpSocket(options.host, options.port)
        var closeSocketOnError = true
        try {
            val serverName = options.servername ?: options.host
            val rejectUnauthorized = options.rejectUnauthorized
            val customCaDers = parseCertList(options.ca)

            val credBuf = ByteArray(SCHANNEL_CRED_SIZE)
            writeUInt32LE(credBuf, 0, SCHANNEL_CRED_VERSION)
            val baseFlags = SCH_CRED_NO_DEFAULT_CREDS or SCH_USE_STRONG_CRYPTO
            val credFlags = if (!rejectUnauthorized || customCaDers.isNotEmpty()) {
                baseFlags or SCH_CRED_MANUAL_CRED_VALIDATION
            } else {
                baseFlags or SCH_CRED_AUTO_CRED_VALIDATION
            }
            writeUInt32LE(credBuf, 72, credFlags)

            val credHandle = allocCredHandle()
            val statusCred = memScoped {
                val tsExpiry = allocArray<ULongVar>(2)
                credBuf.usePinned { cPin ->
                    val providerPtr = UNIFIED_SECURITY_PROVIDER.wcstr.getPointer(this)
                    fnAcquireCredentialsHandleW(
                        null,
                        providerPtr,
                        SECPKG_CRED_OUTBOUND,
                        null,
                        cPin.addressOf(0),
                        null,
                        null,
                        credHandle.ptr(),
                        tsExpiry
                    )
                }
            }
            if (statusCred != SEC_E_OK) {
                credHandle.freePin()
                throw KNodeException("AcquireCredentialsHandleW failed: 0x${statusCred.toUInt().toString(16)}", code = "ERR_TLS_CRED")
            }

            var ctxtHandle: SecHandleHolder? = null
            val leftoverEncrypted = ArrayDeque<Byte>()
            try {
                val reqFlags = ISC_REQ_SEQUENCE_DETECT or
                    ISC_REQ_REPLAY_DETECT or
                    ISC_REQ_CONFIDENTIALITY or
                    ISC_REQ_ALLOCATE_MEMORY or
                    ISC_REQ_STREAM or
                    (if (!rejectUnauthorized || customCaDers.isNotEmpty()) ISC_REQ_MANUAL_CRED_VALIDATION else 0u)

                val rxStash = ByteArrayList()
                var firstRound = true
                var handshakeDone = false

                while (!handshakeDone) {
                    val outHolder = memScoped {
                        val outBufDesc = allocArray<ByteVar>(SECBUFFER_DESC_SIZE)
                        val outBuf = allocArray<ByteVar>(SECBUFFER_SIZE)
                        writeSecBuffer(outBuf, 0u, SECBUFFER_EMPTY, null)
                        writeSecBufferDesc(outBufDesc, 1u, outBuf)

                        val outAttrVar = alloc<UIntVar>()
                        val tsExpiry = allocArray<ULongVar>(2)
                        val curCtxt = ctxtHandle
                        val newCtxt = curCtxt ?: allocSecHandle()

                        val inRaw = rxStash.toByteArray()
                        val targetNameW = serverName.wcstr.getPointer(this)
                        val alpnWire = if (firstRound && options.alpnProtocols.isNotEmpty()) {
                            encodeAlpnSecBufferPayload(options.alpnProtocols)
                        } else {
                            null
                        }

                        val secStatus = try {
                            inRaw.usePinned { inPin ->
                                val alpnPin = alpnWire?.pin()
                                try {
                                    val inBufDesc = if (inRaw.isNotEmpty() || alpnWire != null) {
                                        val count = (if (inRaw.isNotEmpty()) 2 else 0) + (if (alpnWire != null) 1 else 0)
                                        val inBufs = allocArray<ByteVar>(count * SECBUFFER_SIZE)
                                        var bIdx = 0
                                        if (alpnWire != null && alpnPin != null) {
                                            writeSecBuffer(inBufs, alpnWire.size.toUInt(), SECBUFFER_APPLICATION_PROTOCOLS, alpnPin.addressOf(0), bIdx++)
                                        }
                                        if (inRaw.isNotEmpty()) {
                                            writeSecBuffer(inBufs, inRaw.size.toUInt(), SECBUFFER_TOKEN, inPin.addressOf(0), bIdx++)
                                            writeSecBuffer(inBufs, 0u, SECBUFFER_EMPTY, null, bIdx++)
                                        }
                                        val desc = allocArray<ByteVar>(SECBUFFER_DESC_SIZE)
                                        writeSecBufferDesc(desc, count.toUInt(), inBufs)
                                        Pair(desc, inBufs)
                                    } else {
                                        null
                                    }

                                    val res = fnInitializeSecurityContextW(
                                        credHandle.ptr(),
                                        curCtxt?.ptr(),
                                        targetNameW,
                                        reqFlags,
                                        0u,
                                        SECURITY_NATIVE_DREP,
                                        inBufDesc?.first,
                                        0u,
                                        newCtxt.ptr(),
                                        outBufDesc,
                                        outAttrVar.ptr,
                                        tsExpiry
                                    )

                                    // Inspect SECBUFFER_EXTRA inside inBufs
                                    val outTokenBytes = readSecBufferBytes(outBuf, freeAfterRead = true)
                                    val extraBytes = inBufDesc?.let { (_, bufs) ->
                                        val totalCount = (if (inRaw.isNotEmpty()) 2 else 0) + (if (alpnWire != null) 1 else 0)
                                        findExtraBytes(inRaw, bufs, totalCount)
                                    }
                                    Triple(res, outTokenBytes, extraBytes)
                                } finally {
                                    alpnPin?.unpin()
                                }
                            }
                        } catch (err: Throwable) {
                            if (curCtxt == null) newCtxt.freePin()
                            throw err
                        }

                        val status = secStatus.first
                        val outToken = secStatus.second
                        val extra = secStatus.third
                        if (ctxtHandle == null && (status == SEC_E_OK || status == SEC_I_CONTINUE_NEEDED || status == SEC_I_INCOMPLETE_CREDENTIALS)) {
                            ctxtHandle = newCtxt
                        } else if (curCtxt == null) {
                            newCtxt.freePin()
                        }
                        firstRound = false

                        if (outToken != null && outToken.isNotEmpty()) {
                            sendAllTcp(sock, outToken)
                        }

                        when (status) {
                            SEC_E_OK -> {
                                rxStash.clear()
                                if (extra != null) {
                                    for (b in extra) leftoverEncrypted.addLast(b)
                                }
                                handshakeDone = true
                                null
                            }
                            SEC_I_CONTINUE_NEEDED -> {
                                rxStash.clear()
                                if (extra != null) rxStash.addAll(extra)
                                false
                            }
                            SEC_I_INCOMPLETE_CREDENTIALS -> {
                                rxStash.clear()
                                if (extra != null) rxStash.addAll(extra)
                                true
                            }
                            SEC_E_INCOMPLETE_MESSAGE -> {
                                val more = recvChunkTcp(sock, 16384)
                                    ?: throw KNodeException("TLS handshake closed unexpectedly", code = "ECONNRESET")
                                rxStash.addAll(more)
                                null
                            }
                            else -> {
                                throw KNodeException(
                                    "Schannel client handshake failed: 0x${status.toUInt().toString(16)}",
                                    code = "ERR_TLS_HANDSHAKE"
                                )
                            }
                        }
                    }

                    if (outHolder == false && rxStash.isEmpty) {
                        val more = recvChunkTcp(sock, 16384)
                            ?: throw KNodeException("TLS handshake EOF before completion", code = "ECONNRESET")
                        rxStash.addAll(more)
                    }
                }

                val activeCtxt = ctxtHandle
                    ?: throw KNodeException("TLS context missing after handshake", code = "ERR_TLS_HANDSHAKE")
                val streamSizes = queryStreamSizes(activeCtxt)
                val peerCertDer = queryRemoteCertDer(activeCtxt)
                val (authorized, authErr) = evaluateClientTrust(
                    ctxt = activeCtxt,
                    serverName = serverName,
                    customCaDers = customCaDers,
                    rejectUnauthorized = rejectUnauthorized
                )
                if (rejectUnauthorized && !authorized) {
                    throw KNodeException("TLS certificate verification failed: $authErr", code = "DEPTH_ZERO_SELF_SIGNED_CERT")
                }

                val negotiatedAlpn = queryAlpn(activeCtxt)
                val (proto, cipher) = queryConnInfo(activeCtxt)
                closeSocketOnError = false
                return Win32TlsConnection(
                    sock = sock,
                    credHandle = credHandle,
                    ctxtHandle = activeCtxt,
                    streamSizes = streamSizes,
                    initialEncrypted = leftoverEncrypted,
                    peerCertDer = peerCertDer,
                    authorized = authorized,
                    authorizationError = authErr,
                    alpnProtocol = negotiatedAlpn,
                    protocol = proto,
                    cipherName = cipher,
                    certResources = null
                )
            } catch (err: Throwable) {
                ctxtHandle?.let {
                    fnDeleteSecurityContext(it.ptr())
                    it.freePin()
                }
                fnFreeCredentialsHandle(credHandle.ptr())
                credHandle.freePin()
                throw err
            }
        } finally {
            if (closeSocketOnError) {
                closesocket(sock)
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
        val certResources = createServerCertResources(tlsOptions)
        try {
            val sock = bindAndListenTcp(host, port, backlog, exclusive, ipv6Only)
            val boundAddr = querySocketAddress(sock) ?: KNodeSocketAddress(host, "IPv4", port)
            return Win32TlsListener(sock, boundAddr, tlsOptions, certResources)
        } catch (err: Throwable) {
            certResources.dispose()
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

    private class Win32TlsListener(
        private val listenSock: SOCKET,
        override val boundAddress: KNodeSocketAddress,
        private val tlsOptions: KNodeTlsOptions,
        private val certResources: ServerCertResources
    ) : TlsTransportListener {
        private val closeLock = KNodePlatformLock()
        private var closed = false

        override fun acceptNext(): TlsTransportConnection? {
            while (!closeLock.withLock { closed }) {
                val clientSock = accept(listenSock, null, null)
                if (clientSock == INVALID_SOCKET) {
                    if (closeLock.withLock { closed }) return null
                    val err = WSAGetLastError()
                    if (err == 10004 || err == 10038) return null
                    throw Win32ErrorTranslator.toSystemException("accept", err.toUInt())
                }
                return acceptServerHandshake(clientSock)
            }
            return null
        }

        private fun acceptServerHandshake(sock: SOCKET): TlsTransportConnection {
            var closeSocketOnError = true
            try {
                val credBuf = ByteArray(SCHANNEL_CRED_SIZE)
                writeUInt32LE(credBuf, 0, SCHANNEL_CRED_VERSION)
                writeUInt32LE(credBuf, 4, 1u) // cCreds
                writePointer(credBuf, 8, certResources.certPtrArray.rawValue.toLong()) // paCred
                writeUInt32LE(credBuf, 72, SCH_CRED_NO_DEFAULT_CREDS or SCH_USE_STRONG_CRYPTO)

                val credHandle = allocCredHandle()
                val statusCred = memScoped {
                    val tsExpiry = allocArray<ULongVar>(2)
                    credBuf.usePinned { cPin ->
                        val providerPtr = UNIFIED_SECURITY_PROVIDER.wcstr.getPointer(this)
                        fnAcquireCredentialsHandleW(
                            null,
                            providerPtr,
                            SECPKG_CRED_INBOUND,
                            null,
                            cPin.addressOf(0),
                            null,
                            null,
                            credHandle.ptr(),
                            tsExpiry
                        )
                    }
                }
                if (statusCred != SEC_E_OK) {
                    credHandle.freePin()
                    throw KNodeException("Server AcquireCredentialsHandleW failed: 0x${statusCred.toUInt().toString(16)}", code = "ERR_TLS_CRED")
                }

                var ctxtHandle: SecHandleHolder? = null
                val leftoverEncrypted = ArrayDeque<Byte>()
                try {
                    val reqFlags = ASC_REQ_SEQUENCE_DETECT or
                        ASC_REQ_REPLAY_DETECT or
                        ASC_REQ_CONFIDENTIALITY or
                        ASC_REQ_ALLOCATE_MEMORY or
                        ASC_REQ_STREAM
                    val rxStash = ByteArrayList()
                    var firstRound = true

                    val firstBytes = recvChunkTcp(sock, 16384)
                        ?: throw KNodeException("TLS server EOF before ClientHello", code = "ECONNRESET")
                    rxStash.addAll(firstBytes)

                    var handshakeDone = false
                    while (!handshakeDone) {
                        val status = memScoped {
                            val inRaw = rxStash.toByteArray()
                            val alpnWire = if (firstRound && tlsOptions.alpnProtocols.isNotEmpty()) {
                                encodeAlpnServerPayload(tlsOptions.alpnProtocols)
                            } else {
                                null
                            }

                            val outBufDesc = allocArray<ByteVar>(SECBUFFER_DESC_SIZE)
                            val outBuf = allocArray<ByteVar>(SECBUFFER_SIZE)
                            writeSecBuffer(outBuf, 0u, SECBUFFER_EMPTY, null)
                            writeSecBufferDesc(outBufDesc, 1u, outBuf)

                            val outAttrVar = alloc<UIntVar>()
                            val tsExpiry = allocArray<ULongVar>(2)
                            val curCtxt = ctxtHandle
                            val newCtxt = curCtxt ?: allocSecHandle()

                            val secRes = try {
                                inRaw.usePinned { inPin ->
                                    val alpnPin = alpnWire?.pin()
                                    try {
                                        val count = 2 + (if (alpnWire != null) 1 else 0)
                                        val inBufs = allocArray<ByteVar>(count * SECBUFFER_SIZE)
                                        var bIdx = 0
                                        writeSecBuffer(inBufs, inRaw.size.toUInt(), SECBUFFER_TOKEN, inPin.addressOf(0), bIdx++)
                                        writeSecBuffer(inBufs, 0u, SECBUFFER_EMPTY, null, bIdx++)
                                        if (alpnWire != null && alpnPin != null) {
                                            writeSecBuffer(inBufs, alpnWire.size.toUInt(), SECBUFFER_APPLICATION_PROTOCOLS, alpnPin.addressOf(0), bIdx++)
                                        }
                                        val inDesc = allocArray<ByteVar>(SECBUFFER_DESC_SIZE)
                                        writeSecBufferDesc(inDesc, count.toUInt(), inBufs)

                                        val rc = fnAcceptSecurityContext(
                                            credHandle.ptr(),
                                            curCtxt?.ptr(),
                                            inDesc,
                                            reqFlags,
                                            SECURITY_NATIVE_DREP,
                                            newCtxt.ptr(),
                                            outBufDesc,
                                            outAttrVar.ptr,
                                            tsExpiry
                                        )
                                        val outToken = readSecBufferBytes(outBuf, freeAfterRead = true)
                                        val extra = findExtraBytes(inRaw, inBufs, count)
                                        Triple(rc, outToken, extra)
                                    } finally {
                                        alpnPin?.unpin()
                                    }
                                }
                            } catch (err: Throwable) {
                                if (curCtxt == null) newCtxt.freePin()
                                throw err
                            }

                            val rc = secRes.first
                            val outToken = secRes.second
                            val extra = secRes.third
                            if (ctxtHandle == null && (rc == SEC_E_OK || rc == SEC_I_CONTINUE_NEEDED)) {
                                ctxtHandle = newCtxt
                            } else if (curCtxt == null) {
                                newCtxt.freePin()
                            }
                            if (rc != SEC_E_INCOMPLETE_MESSAGE) {
                                firstRound = false
                            }
                            if (outToken != null && outToken.isNotEmpty()) {
                                sendAllTcp(sock, outToken)
                            }

                            when (rc) {
                                SEC_E_OK -> {
                                    rxStash.clear()
                                    if (extra != null) {
                                        for (b in extra) leftoverEncrypted.addLast(b)
                                    }
                                    handshakeDone = true
                                }
                                SEC_I_CONTINUE_NEEDED -> {
                                    rxStash.clear()
                                    if (extra != null) rxStash.addAll(extra)
                                    if (rxStash.isEmpty) {
                                        val more = recvChunkTcp(sock, 16384)
                                            ?: throw KNodeException("TLS server EOF during handshake", code = "ECONNRESET")
                                        rxStash.addAll(more)
                                    }
                                }
                                SEC_E_INCOMPLETE_MESSAGE -> {
                                    val more = recvChunkTcp(sock, 16384)
                                        ?: throw KNodeException("TLS server EOF on incomplete record", code = "ECONNRESET")
                                    rxStash.addAll(more)
                                }
                                else -> throw KNodeException(
                                    "Schannel server handshake failed: 0x${rc.toUInt().toString(16)}",
                                    code = "ERR_TLS_HANDSHAKE"
                                )
                            }
                            rc
                        }
                        if (status == SEC_E_OK) break
                    }

                    val activeCtxt = ctxtHandle
                        ?: throw KNodeException("TLS context missing", code = "ERR_TLS_HANDSHAKE")
                    val streamSizes = queryStreamSizes(activeCtxt)
                    val peerCertDer = queryRemoteCertDer(activeCtxt)
                    val negotiatedAlpn = queryAlpn(activeCtxt)
                    val (proto, cipher) = queryConnInfo(activeCtxt)
                    closeSocketOnError = false
                    return Win32TlsConnection(
                        sock = sock,
                        credHandle = credHandle,
                        ctxtHandle = activeCtxt,
                        streamSizes = streamSizes,
                        initialEncrypted = leftoverEncrypted,
                        peerCertDer = peerCertDer,
                        authorized = true,
                        authorizationError = null,
                        alpnProtocol = negotiatedAlpn,
                        protocol = proto,
                        cipherName = cipher,
                        certResources = null
                    )
                } catch (err: Throwable) {
                    ctxtHandle?.let {
                        fnDeleteSecurityContext(it.ptr())
                        it.freePin()
                    }
                    fnFreeCredentialsHandle(credHandle.ptr())
                    credHandle.freePin()
                    throw TlsClientHandshakeException(err)
                }
            } finally {
                if (closeSocketOnError) closesocket(sock)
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
                closesocket(listenSock)
                certResources.dispose()
            }
        }
    }

    private class Win32TlsConnection(
        private val sock: SOCKET,
        private val credHandle: SecHandleHolder,
        private val ctxtHandle: SecHandleHolder,
        private val streamSizes: StreamSizes,
        initialEncrypted: ArrayDeque<Byte>,
        private val peerCertDer: ByteArray?,
        override val authorized: Boolean,
        override val authorizationError: String?,
        override val alpnProtocol: String?,
        override val protocol: String?,
        override val cipherName: String?,
        private val certResources: ServerCertResources?
    ) : TlsTransportConnection {
        private val lock = KNodePlatformLock()
        private var closed = false
        private val encStash = ByteArrayList()
        private val decPlainStash = ArrayDeque<Byte>()

        init {
            while (initialEncrypted.isNotEmpty()) {
                encStash.add(initialEncrypted.removeFirst())
            }
        }

        override val localAddress: String?
            get() = querySocketAddress(sock)?.address

        override val localPort: Int?
            get() = querySocketAddress(sock)?.port

        override val remoteAddress: String?
            get() = queryPeerAddress(sock)?.address

        override val remotePort: Int?
            get() = queryPeerAddress(sock)?.port

        override val remoteFamily: String?
            get() = queryPeerAddress(sock)?.family

        override fun getPeerCertificate(detailed: Boolean): KNodeTlsPeerCertificate? {
            val der = peerCertDer ?: return null
            return PemCertParser.decodePeerCertificateDer(der, detailed)
        }

        override fun readChunk(maxBytes: Int): ByteArray? {
            if (maxBytes <= 0) return ByteArray(0)
            if (decPlainStash.isNotEmpty()) {
                return drainPlain(maxBytes)
            }

            while (!lock.withLock { closed }) {
                if (encStash.isEmpty) {
                    val more = recvChunkTcp(sock, 32768) ?: return null
                    encStash.addAll(more)
                }

                val working = encStash.toByteArray()
                val decResult = decryptOneRecord(working)
                when (decResult.kind) {
                    DecryptKind.OK -> {
                        encStash.clear()
                        if (decResult.extra != null) encStash.addAll(decResult.extra)
                        val plain = decResult.plain
                        if (plain != null && plain.isNotEmpty()) {
                            for (b in plain) decPlainStash.addLast(b)
                            return drainPlain(maxBytes)
                        }
                    }
                    DecryptKind.INCOMPLETE -> {
                        val more = recvChunkTcp(sock, 32768) ?: return null
                        encStash.addAll(more)
                    }
                    DecryptKind.CONTEXT_EXPIRED -> {
                        return null
                    }
                    DecryptKind.RENEGOTIATE -> {
                        encStash.clear()
                        if (decResult.extra != null) encStash.addAll(decResult.extra)
                    }
                }
            }
            return null
        }

        private fun drainPlain(maxBytes: Int): ByteArray {
            val n = minOf(maxBytes, decPlainStash.size)
            val out = ByteArray(n)
            for (i in 0 until n) out[i] = decPlainStash.removeFirst()
            return out
        }

        override fun writeBytes(data: ByteArray) {
            if (data.isEmpty()) return
            var off = 0
            val maxMsg = streamSizes.cbMaximumMessage.coerceAtLeast(1024)
            while (off < data.size) {
                val len = minOf(maxMsg, data.size - off)
                val packet = encryptRecord(data, off, len)
                sendAllTcp(sock, packet)
                off += len
            }
        }

        override fun shutdownWrite(): Boolean {
            if (lock.withLock { closed }) return true
            try {
                memScoped {
                    val tokVar = alloc<UIntVar>()
                    tokVar.value = SCHANNEL_SHUTDOWN
                    val inBuf = allocArray<ByteVar>(SECBUFFER_SIZE)
                    writeSecBuffer(inBuf, 4u, SECBUFFER_TOKEN, tokVar.ptr)
                    val desc = allocArray<ByteVar>(SECBUFFER_DESC_SIZE)
                    writeSecBufferDesc(desc, 1u, inBuf)
                    fnApplyControlToken(ctxtHandle.ptr(), desc)

                    val outBuf = allocArray<ByteVar>(SECBUFFER_SIZE)
                    writeSecBuffer(outBuf, 0u, SECBUFFER_EMPTY, null)
                    val outDesc = allocArray<ByteVar>(SECBUFFER_DESC_SIZE)
                    writeSecBufferDesc(outDesc, 1u, outBuf)
                    val outAttrVar = alloc<UIntVar>()
                    val tsExpiry = allocArray<ULongVar>(2)
                    val rc = fnInitializeSecurityContextW(
                        credHandle.ptr(),
                        ctxtHandle.ptr(),
                        null,
                        ISC_REQ_SEQUENCE_DETECT or ISC_REQ_REPLAY_DETECT or ISC_REQ_CONFIDENTIALITY or ISC_REQ_ALLOCATE_MEMORY or ISC_REQ_STREAM,
                        0u,
                        SECURITY_NATIVE_DREP,
                        null,
                        0u,
                        ctxtHandle.ptr(),
                        outDesc,
                        outAttrVar.ptr,
                        tsExpiry
                    )
                    if (rc == SEC_E_OK || rc == SEC_I_CONTEXT_EXPIRED) {
                        val bytes = readSecBufferBytes(outBuf, freeAfterRead = true)
                        if (bytes != null && bytes.isNotEmpty()) {
                            sendAllTcp(sock, bytes)
                        }
                    }
                }
            } catch (_: KNodeSystemException) {
                // Socket may already be closed by peer during close_notify
            }
            shutdown(sock, SD_SEND)
            return true
        }

        override fun close() {
            val doClose = lock.withLock {
                if (closed) false else {
                    closed = true
                    true
                }
            }
            if (doClose) {
                shutdown(sock, SD_BOTH)
                closesocket(sock)
                fnDeleteSecurityContext(ctxtHandle.ptr())
                ctxtHandle.freePin()
                fnFreeCredentialsHandle(credHandle.ptr())
                credHandle.freePin()
                certResources?.dispose()
            }
        }

        override fun setNoDelay(noDelay: Boolean) {
            memScoped {
                val v = alloc<IntVar>()
                v.value = if (noDelay) 1 else 0
                setsockopt(sock, IPPROTO_TCP, TCP_NODELAY, v.ptr.reinterpret(), 4)
            }
        }

        override fun setKeepAlive(enable: Boolean, initialDelayMs: Long) {
            memScoped {
                val v = alloc<IntVar>()
                v.value = if (enable) 1 else 0
                setsockopt(sock, SOL_SOCKET, SO_KEEPALIVE, v.ptr.reinterpret(), 4)
            }
        }

        private fun encryptRecord(data: ByteArray, offset: Int, len: Int): ByteArray = memScoped {
            val totalSize = streamSizes.cbHeader + len + streamSizes.cbTrailer
            val recordBuf = ByteArray(totalSize)
            data.copyInto(recordBuf, streamSizes.cbHeader, offset, offset + len)

            val encryptedLen = recordBuf.usePinned { pin ->
                val bufs = allocArray<ByteVar>(4 * SECBUFFER_SIZE)
                writeSecBuffer(bufs, streamSizes.cbHeader.toUInt(), SECBUFFER_STREAM_HEADER, pin.addressOf(0), 0)
                writeSecBuffer(bufs, len.toUInt(), SECBUFFER_DATA, pin.addressOf(streamSizes.cbHeader), 1)
                writeSecBuffer(bufs, streamSizes.cbTrailer.toUInt(), SECBUFFER_STREAM_TRAILER, pin.addressOf(streamSizes.cbHeader + len), 2)
                writeSecBuffer(bufs, 0u, SECBUFFER_EMPTY, null, 3)

                val desc = allocArray<ByteVar>(SECBUFFER_DESC_SIZE)
                writeSecBufferDesc(desc, 4u, bufs)
                val rc = fnEncryptMessage(ctxtHandle.ptr(), 0u, desc, 0u)
                if (rc != SEC_E_OK) {
                    throw KNodeException("EncryptMessage failed: 0x${rc.toUInt().toString(16)}", code = "ERR_TLS_WRITE")
                }
                val hLen = readUInt32LE(bufs, 0).toInt()
                val dLen = readUInt32LE(bufs, SECBUFFER_SIZE).toInt()
                val tLen = readUInt32LE(bufs, 2 * SECBUFFER_SIZE).toInt()
                hLen + dLen + tLen
            }
            recordBuf.copyOf(encryptedLen)
        }

        private fun decryptOneRecord(working: ByteArray): DecryptResult = memScoped {
            val copy = working.copyOf()
            copy.usePinned { pin ->
                val bufs = allocArray<ByteVar>(4 * SECBUFFER_SIZE)
                writeSecBuffer(bufs, copy.size.toUInt(), SECBUFFER_DATA, pin.addressOf(0), 0)
                writeSecBuffer(bufs, 0u, SECBUFFER_EMPTY, null, 1)
                writeSecBuffer(bufs, 0u, SECBUFFER_EMPTY, null, 2)
                writeSecBuffer(bufs, 0u, SECBUFFER_EMPTY, null, 3)
                val desc = allocArray<ByteVar>(SECBUFFER_DESC_SIZE)
                writeSecBufferDesc(desc, 4u, bufs)

                val rc = fnDecryptMessage(ctxtHandle.ptr(), desc, 0u, null)
                when (rc) {
                    SEC_E_OK, SEC_I_RENEGOTIATE -> {
                        var plain: ByteArray? = null
                        var extra: ByteArray? = null
                        for (i in 0 until 4) {
                            val bOff = i * SECBUFFER_SIZE
                            val type = readUInt32LE(bufs, bOff + 4)
                            val size = readUInt32LE(bufs, bOff).toInt()
                            val ptrVal = readPointer(bufs, bOff + 8)
                            if (ptrVal != null && size > 0) {
                                if (type == SECBUFFER_DATA && plain == null) {
                                    plain = copyPointerBytes(ptrVal, size)
                                } else if (type == SECBUFFER_EXTRA && extra == null) {
                                    extra = copyPointerBytes(ptrVal, size)
                                }
                            }
                        }
                        DecryptResult(
                            kind = if (rc == SEC_I_RENEGOTIATE) DecryptKind.RENEGOTIATE else DecryptKind.OK,
                            plain = plain,
                            extra = extra
                        )
                    }
                    SEC_E_INCOMPLETE_MESSAGE -> DecryptResult(DecryptKind.INCOMPLETE, null, null)
                    SEC_I_CONTEXT_EXPIRED -> DecryptResult(DecryptKind.CONTEXT_EXPIRED, null, null)
                    else -> throw KNodeException("DecryptMessage failed: 0x${rc.toUInt().toString(16)}", code = "ERR_TLS_READ")
                }
            }
        }
    }

    private enum class DecryptKind { OK, INCOMPLETE, CONTEXT_EXPIRED, RENEGOTIATE }

    private data class DecryptResult(val kind: DecryptKind, val plain: ByteArray?, val extra: ByteArray?)

    private data class StreamSizes(val cbHeader: Int, val cbTrailer: Int, val cbMaximumMessage: Int)

    private class SecHandleHolder(private val storage: ByteArray) {
        private val pinned = storage.pin()
        private var freed = false
        fun ptr(): COpaquePointer = pinned.addressOf(0)
        fun freePin() {
            if (!freed) {
                freed = true
                pinned.unpin()
            }
        }
    }

    private class ServerCertResources(
        val store: COpaquePointer,
        val certContext: COpaquePointer,
        val keyHandle: COpaquePointer,
        val provHandle: COpaquePointer,
        val certPtrArray: COpaquePointer
    ) {
        private var disposed = false
        private var arrayHolder: ByteArray? = null
        private var arrayPin: kotlinx.cinterop.Pinned<ByteArray>? = null

        fun attachArrayPin(arr: ByteArray, pin: kotlinx.cinterop.Pinned<ByteArray>) {
            arrayHolder = arr
            arrayPin = pin
        }

        fun dispose() {
            if (disposed) return
            disposed = true
            arrayPin?.unpin()
            fnCertFreeCertificateContext(certContext)
            fnCertCloseStore(store, 0u)
            fnNCryptDeleteKey(keyHandle, 0u)
            fnNCryptFreeObject(provHandle)
        }
    }

    private class ByteArrayList {
        private var buf = ByteArray(1024)
        private var size = 0
        val isEmpty: Boolean get() = size == 0

        fun add(b: Byte) {
            ensure(size + 1)
            buf[size++] = b
        }

        fun addAll(src: ByteArray) {
            ensure(size + src.size)
            src.copyInto(buf, size)
            size += src.size
        }

        fun clear() {
            size = 0
        }

        fun toByteArray(): ByteArray = buf.copyOf(size)

        private fun ensure(needed: Int) {
            if (needed <= buf.size) return
            var next = buf.size * 2
            while (next < needed) next *= 2
            buf = buf.copyOf(next)
        }
    }

    private companion object {
        const val UNIFIED_SECURITY_PROVIDER = "Microsoft Unified Security Protocol Provider"
        const val MS_KEY_STORAGE_PROVIDER = "Microsoft Software Key Storage Provider"
        const val NCRYPT_PKCS8_PRIVATE_KEY_BLOB = "PKCS8_PRIVATEKEY"

        const val SECPKG_CRED_INBOUND = 1u
        const val SECPKG_CRED_OUTBOUND = 2u
        const val SECURITY_NATIVE_DREP = 0x10u

        const val SCHANNEL_CRED_VERSION = 4u
        const val SCHANNEL_CRED_SIZE = 80
        const val SCH_CRED_MANUAL_CRED_VALIDATION = 0x00000008u
        const val SCH_CRED_NO_DEFAULT_CREDS = 0x00000010u
        const val SCH_CRED_AUTO_CRED_VALIDATION = 0x00000020u
        const val SCH_USE_STRONG_CRYPTO = 0x00400000u

        const val ISC_REQ_REPLAY_DETECT = 0x00000004u
        const val ISC_REQ_SEQUENCE_DETECT = 0x00000008u
        const val ISC_REQ_CONFIDENTIALITY = 0x00000010u
        const val ISC_REQ_ALLOCATE_MEMORY = 0x00000100u
        const val ISC_REQ_STREAM = 0x00008000u
        const val ISC_REQ_MANUAL_CRED_VALIDATION = 0x00080000u

        const val ASC_REQ_REPLAY_DETECT = 0x00000004u
        const val ASC_REQ_SEQUENCE_DETECT = 0x00000008u
        const val ASC_REQ_CONFIDENTIALITY = 0x00000010u
        const val ASC_REQ_ALLOCATE_MEMORY = 0x00000100u
        const val ASC_REQ_STREAM = 0x00008000u

        const val SECBUFFER_EMPTY = 0u
        const val SECBUFFER_DATA = 1u
        const val SECBUFFER_TOKEN = 2u
        const val SECBUFFER_EXTRA = 5u
        const val SECBUFFER_STREAM_TRAILER = 6u
        const val SECBUFFER_STREAM_HEADER = 7u
        const val SECBUFFER_APPLICATION_PROTOCOLS = 18u

        const val SECBUFFER_SIZE = 16
        const val SECBUFFER_DESC_SIZE = 16
        const val SECBUFFER_VERSION = 0u

        const val SECPKG_ATTR_STREAM_SIZES = 4u
        const val SECPKG_ATTR_APPLICATION_PROTOCOL = 35u
        const val SECPKG_ATTR_REMOTE_CERT_CONTEXT = 83u
        const val SECPKG_ATTR_CONNECTION_INFO = 90u

        const val SCHANNEL_SHUTDOWN = 1u
        const val SEC_E_OK = 0
        const val SEC_I_CONTINUE_NEEDED = 0x00090312
        const val SEC_I_CONTEXT_EXPIRED = 0x00090317
        const val SEC_I_RENEGOTIATE = 0x00090321
        const val SEC_I_INCOMPLETE_CREDENTIALS = 0x00090320
        val SEC_E_INCOMPLETE_MESSAGE = 0x80090318.toInt()

        const val CERT_STORE_PROV_MEMORY = 2
        const val CERT_STORE_CREATE_NEW_FLAG = 0x00002000u
        const val X509_PKCS7_ENCODING = 0x00010001u
        const val CERT_STORE_ADD_ALWAYS = 4u
        const val CERT_KEY_PROV_INFO_PROP_ID = 2u
        const val NCRYPTBUFFER_PKCS_KEY_NAME = 45u
        const val NCRYPT_OVERWRITE_KEY_FLAG = 0x00000080u

        const val TCP_NODELAY = 1
        const val SD_SEND = 1
        const val SD_BOTH = 2

        private var wsaDone = false
        private val wsaLock = KNodePlatformLock()

        private fun ensureWsaInitialized() {
            wsaLock.withLock {
                if (!wsaDone) {
                    memScoped {
                        val ws = alloc<WSADATA>()
                        val rc = WSAStartup(0x0202u, ws.ptr)
                        if (rc != 0) throw Win32ErrorTranslator.toSystemException("WSAStartup", rc.toUInt())
                    }
                    wsaDone = true
                }
            }
        }

        private val secur32Lib by lazy { Win32DynamicLibraryLoader.openLibrary("secur32") }
        private val crypt32Lib by lazy { Win32DynamicLibraryLoader.openLibrary("crypt32") }
        private val ncryptLib by lazy { Win32DynamicLibraryLoader.openLibrary("ncrypt") }

        private fun sproc(lib: platform.windows.HMODULE, name: String): COpaquePointer =
            Win32DynamicLibraryLoader.getProcAddress(lib, name)
                ?: throw KNodeSystemException("ENOSYS", -40, name, "Missing Win32 TLS symbol $name")

        private val fnAcquireCredentialsHandleW: CPointer<
            CFunction<(COpaquePointer?, COpaquePointer?, UInt, COpaquePointer?, COpaquePointer?, COpaquePointer?, COpaquePointer?, COpaquePointer, COpaquePointer?) -> Int>
        > by lazy { sproc(secur32Lib, "AcquireCredentialsHandleW").reinterpret() }

        private val fnInitializeSecurityContextW: CPointer<
            CFunction<(COpaquePointer, COpaquePointer?, COpaquePointer?, UInt, UInt, UInt, COpaquePointer?, UInt, COpaquePointer?, COpaquePointer?, CPointer<UIntVar>, COpaquePointer?) -> Int>
        > by lazy { sproc(secur32Lib, "InitializeSecurityContextW").reinterpret() }

        private val fnAcceptSecurityContext: CPointer<
            CFunction<(COpaquePointer, COpaquePointer?, COpaquePointer?, UInt, UInt, COpaquePointer, COpaquePointer?, CPointer<UIntVar>, COpaquePointer?) -> Int>
        > by lazy { sproc(secur32Lib, "AcceptSecurityContext").reinterpret() }

        private val fnEncryptMessage: CPointer<
            CFunction<(COpaquePointer, UInt, COpaquePointer, UInt) -> Int>
        > by lazy { sproc(secur32Lib, "EncryptMessage").reinterpret() }

        private val fnDecryptMessage: CPointer<
            CFunction<(COpaquePointer, COpaquePointer, UInt, CPointer<UIntVar>?) -> Int>
        > by lazy { sproc(secur32Lib, "DecryptMessage").reinterpret() }

        private val fnApplyControlToken: CPointer<
            CFunction<(COpaquePointer, COpaquePointer) -> Int>
        > by lazy { sproc(secur32Lib, "ApplyControlToken").reinterpret() }

        private val fnQueryContextAttributesW: CPointer<
            CFunction<(COpaquePointer, UInt, COpaquePointer) -> Int>
        > by lazy { sproc(secur32Lib, "QueryContextAttributesW").reinterpret() }

        private val fnDeleteSecurityContext: CPointer<
            CFunction<(COpaquePointer) -> Int>
        > by lazy { sproc(secur32Lib, "DeleteSecurityContext").reinterpret() }

        private val fnFreeCredentialsHandle: CPointer<
            CFunction<(COpaquePointer) -> Int>
        > by lazy { sproc(secur32Lib, "FreeCredentialsHandle").reinterpret() }

        private val fnFreeContextBuffer: CPointer<
            CFunction<(COpaquePointer) -> Int>
        > by lazy { sproc(secur32Lib, "FreeContextBuffer").reinterpret() }

        private val fnCertOpenStore: CPointer<
            CFunction<(Long, UInt, COpaquePointer?, UInt, COpaquePointer?) -> COpaquePointer?>
        > by lazy { sproc(crypt32Lib, "CertOpenStore").reinterpret() }

        private val fnCertCloseStore: CPointer<
            CFunction<(COpaquePointer, UInt) -> Int>
        > by lazy { sproc(crypt32Lib, "CertCloseStore").reinterpret() }

        private val fnCertAddEncodedCertificateToStore: CPointer<
            CFunction<(COpaquePointer, UInt, COpaquePointer, UInt, UInt, CPointer<COpaquePointerVar>?) -> Int>
        > by lazy { sproc(crypt32Lib, "CertAddEncodedCertificateToStore").reinterpret() }

        private val fnCertFreeCertificateContext: CPointer<
            CFunction<(COpaquePointer) -> Int>
        > by lazy { sproc(crypt32Lib, "CertFreeCertificateContext").reinterpret() }

        private val fnCertSetCertificateContextProperty: CPointer<
            CFunction<(COpaquePointer, UInt, UInt, COpaquePointer?) -> Int>
        > by lazy { sproc(crypt32Lib, "CertSetCertificateContextProperty").reinterpret() }

        private val fnCertCreateCertificateChainEngine: CPointer<
            CFunction<(COpaquePointer, CPointer<COpaquePointerVar>) -> Int>
        > by lazy { sproc(crypt32Lib, "CertCreateCertificateChainEngine").reinterpret() }

        private val fnCertFreeCertificateChainEngine: CPointer<
            CFunction<(COpaquePointer) -> Unit>
        > by lazy { sproc(crypt32Lib, "CertFreeCertificateChainEngine").reinterpret() }

        private val fnCertGetCertificateChain: CPointer<
            CFunction<(COpaquePointer?, COpaquePointer, COpaquePointer?, COpaquePointer?, COpaquePointer, UInt, COpaquePointer?, CPointer<COpaquePointerVar>) -> Int>
        > by lazy { sproc(crypt32Lib, "CertGetCertificateChain").reinterpret() }

        private val fnCertFreeCertificateChain: CPointer<
            CFunction<(COpaquePointer) -> Unit>
        > by lazy { sproc(crypt32Lib, "CertFreeCertificateChain").reinterpret() }

        private val fnNCryptOpenStorageProvider: CPointer<
            CFunction<(CPointer<COpaquePointerVar>, COpaquePointer, UInt) -> Int>
        > by lazy { sproc(ncryptLib, "NCryptOpenStorageProvider").reinterpret() }

        private val fnNCryptImportKey: CPointer<
            CFunction<(COpaquePointer, COpaquePointer?, COpaquePointer, COpaquePointer?, CPointer<COpaquePointerVar>, COpaquePointer, UInt, UInt) -> Int>
        > by lazy { sproc(ncryptLib, "NCryptImportKey").reinterpret() }

        private val fnNCryptDeleteKey: CPointer<
            CFunction<(COpaquePointer, UInt) -> Int>
        > by lazy { sproc(ncryptLib, "NCryptDeleteKey").reinterpret() }

        private val fnNCryptFreeObject: CPointer<
            CFunction<(COpaquePointer) -> Int>
        > by lazy { sproc(ncryptLib, "NCryptFreeObject").reinterpret() }

        private fun allocCredHandle(): SecHandleHolder = SecHandleHolder(ByteArray(16))
        private fun allocSecHandle(): SecHandleHolder = SecHandleHolder(ByteArray(16))

        private fun connectTcpSocket(host: String, port: Int): SOCKET = memScoped {
            val hints = alloc<ADDRINFOA>()
            hints.ai_family = AF_UNSPEC
            hints.ai_socktype = SOCK_STREAM
            hints.ai_protocol = IPPROTO_TCP
            val resVar = alloc<CPointerVar<ADDRINFOA>>()
            val rc = getaddrinfo(host, port.toString(), hints.ptr, resVar.ptr)
            if (rc != 0) throw Win32ErrorTranslator.toSystemException("getaddrinfo", rc.toUInt())
            val head = resVar.value ?: throw KNodeException("Unable to resolve $host:$port", code = "EAI_NONAME")
            try {
                var cur: CPointer<ADDRINFOA>? = head
                var lastErr = 0u
                while (cur != null) {
                    val info = cur.pointed
                    val s = socket(info.ai_family, info.ai_socktype, info.ai_protocol)
                    if (s != INVALID_SOCKET) {
                        if (connect(s, info.ai_addr, info.ai_addrlen.toInt()) == 0) {
                            return s
                        }
                        lastErr = WSAGetLastError().toUInt()
                        closesocket(s)
                    } else {
                        lastErr = WSAGetLastError().toUInt()
                    }
                    cur = info.ai_next
                }
                throw Win32ErrorTranslator.toSystemException("connect", lastErr)
            } finally {
                freeaddrinfo(head)
            }
        }

        private fun bindAndListenTcp(
            host: String,
            port: Int,
            backlog: Int,
            exclusive: Boolean,
            ipv6Only: Boolean
        ): SOCKET = memScoped {
            val hints = alloc<ADDRINFOA>()
            hints.ai_family = if (':' in host) AF_INET6 else AF_INET
            hints.ai_socktype = SOCK_STREAM
            hints.ai_protocol = IPPROTO_TCP
            hints.ai_flags = AI_PASSIVE
            val resVar = alloc<CPointerVar<ADDRINFOA>>()
            val rc = getaddrinfo(host, port.toString(), hints.ptr, resVar.ptr)
            if (rc != 0) throw Win32ErrorTranslator.toSystemException("getaddrinfo", rc.toUInt())
            val head = resVar.value ?: throw KNodeException("Unable to bind $host:$port", code = "EAI_NONAME")
            val s = socket(head.pointed.ai_family, SOCK_STREAM, IPPROTO_TCP)
            if (s == INVALID_SOCKET) {
                freeaddrinfo(head)
                throw Win32ErrorTranslator.toSystemException("socket", WSAGetLastError().toUInt())
            }
            try {
                if (!exclusive) {
                    val one = alloc<IntVar>()
                    one.value = 1
                    setsockopt(s, SOL_SOCKET, SO_REUSEADDR, one.ptr.reinterpret(), 4)
                }
                if (head.pointed.ai_family == AF_INET6 && ipv6Only) {
                    val one = alloc<IntVar>()
                    one.value = 1
                    setsockopt(s, 41, 27, one.ptr.reinterpret(), 4)
                }
                if (bind(s, head.pointed.ai_addr, head.pointed.ai_addrlen.toInt()) != 0) {
                    throw Win32ErrorTranslator.toSystemException("bind", WSAGetLastError().toUInt())
                }
                if (listen(s, backlog.coerceAtLeast(1)) != 0) {
                    throw Win32ErrorTranslator.toSystemException("listen", WSAGetLastError().toUInt())
                }
                s
            } catch (err: Throwable) {
                closesocket(s)
                throw err
            } finally {
                freeaddrinfo(head)
            }
        }

        private fun sendAllTcp(sock: SOCKET, data: ByteArray) {
            var off = 0
            data.usePinned { pin ->
                while (off < data.size) {
                    val sent = send(sock, pin.addressOf(off), data.size - off, 0)
                    if (sent <= 0) throw Win32ErrorTranslator.toSystemException("send", WSAGetLastError().toUInt())
                    off += sent
                }
            }
        }

        private fun recvChunkTcp(sock: SOCKET, maxBytes: Int): ByteArray? {
            val buf = ByteArray(maxBytes)
            val n = buf.usePinned { pin -> recv(sock, pin.addressOf(0), maxBytes, 0) }
            if (n == 0) return null
            if (n < 0) {
                val err = WSAGetLastError()
                if (err == 10004 || err == 10038 || err == 10053 || err == 10054) return null
                throw Win32ErrorTranslator.toSystemException("recv", err.toUInt())
            }
            return buf.copyOf(n)
        }

        private fun querySocketAddress(sock: SOCKET): KNodeSocketAddress? = memScoped {
            val storage = alloc<sockaddr_storage>()
            val lenVar = alloc<IntVar>()
            lenVar.value = sizeOf<sockaddr_storage>().toInt()
            if (getsockname(sock, storage.ptr.reinterpret(), lenVar.ptr) != 0) return null
            formatSockAddr(storage.ptr.reinterpret(), lenVar.value)
        }

        private fun queryPeerAddress(sock: SOCKET): KNodeSocketAddress? = memScoped {
            val storage = alloc<sockaddr_storage>()
            val lenVar = alloc<IntVar>()
            lenVar.value = sizeOf<sockaddr_storage>().toInt()
            if (getpeername(sock, storage.ptr.reinterpret(), lenVar.ptr) != 0) return null
            formatSockAddr(storage.ptr.reinterpret(), lenVar.value)
        }

        private fun formatSockAddr(addr: CPointer<sockaddr>, len: Int): KNodeSocketAddress = memScoped {
            val hostBuf = allocArray<ByteVar>(128)
            val servBuf = allocArray<ByteVar>(16)
            val rc = getnameinfo(addr, len, hostBuf, 128u, servBuf, 16u, NI_NUMERICHOST or NI_NUMERICSERV)
            val host = if (rc == 0) hostBuf.toKString() else "0.0.0.0"
            val port = if (rc == 0) servBuf.toKString().toIntOrNull() ?: 0 else 0
            val fam = if (addr.pointed.sa_family.toInt() == AF_INET6) "IPv6" else "IPv4"
            KNodeSocketAddress(host, fam, port)
        }

        private fun parseCertList(pems: List<com.nexustools.knode.buffer.KNodeBuffer>): List<ByteArray> {
            val out = mutableListOf<ByteArray>()
            for (b in pems) {
                out.addAll(PemCertParser.extractPemBlocks(b.toByteArray(), "CERTIFICATE"))
            }
            return out
        }

        private fun createServerCertResources(options: KNodeTlsOptions): ServerCertResources {
            val certBuf = options.cert
                ?: throw KNodeException("tls.createServer requires a PEM/DER certificate", code = "ERR_TLS_CERT_MISSING")
            val certDers = PemCertParser.extractPemBlocks(certBuf.toByteArray(), "CERTIFICATE")
            if (certDers.isEmpty()) {
                throw KNodeException("tls.createServer requires a PEM/DER certificate", code = "ERR_TLS_CERT_MISSING")
            }
            val keyBuf = options.key
                ?: throw KNodeException("tls.createServer requires a PEM/DER private key", code = "ERR_TLS_KEY_MISSING")
            val (kind, keyDer) = PemCertParser.extractPrivateKeyDer(keyBuf.toByteArray())
                ?: throw KNodeException("Invalid private key PEM/DER", code = "ERR_TLS_KEY_INVALID")
            val pkcs8Der = if (kind == "PKCS8") keyDer else {
                throw KNodeException("Win32 Schannel requires PKCS#8 RSA/EC PRIVATE KEY PEM", code = "ERR_TLS_KEY_FORMAT")
            }

            val store = fnCertOpenStore(CERT_STORE_PROV_MEMORY.toLong(), 0u, null, CERT_STORE_CREATE_NEW_FLAG, null)
                ?: throw KNodeException("CertOpenStore(MEMORY) failed", code = "ERR_TLS_CERT")

            var pLeafCert: COpaquePointer? = null
            var hProv: COpaquePointer? = null
            var hKey: COpaquePointer? = null
            try {
                for (i in certDers.indices) {
                    val der = certDers[i]
                    memScoped {
                        val certVar = alloc<COpaquePointerVar>()
                        val ok = der.usePinned { dPin ->
                            fnCertAddEncodedCertificateToStore(
                                store,
                                X509_PKCS7_ENCODING,
                                dPin.addressOf(0),
                                der.size.toUInt(),
                                CERT_STORE_ADD_ALWAYS,
                                if (i == 0) certVar.ptr else null
                            )
                        }
                        if (ok == 0) throw Win32ErrorTranslator.toSystemException("CertAddEncodedCertificateToStore")
                        if (i == 0) pLeafCert = certVar.value
                    }
                }
                val leaf = pLeafCert ?: throw KNodeException("No leaf certificate imported", code = "ERR_TLS_CERT")

                memScoped {
                    val provVar = alloc<COpaquePointerVar>()
                    val stProv = fnNCryptOpenStorageProvider(provVar.ptr, MS_KEY_STORAGE_PROVIDER.wcstr.ptr, 0u)
                    if (stProv != 0) throw KNodeException("NCryptOpenStorageProvider failed: 0x${stProv.toUInt().toString(16)}", code = "ERR_TLS_KEY")
                    hProv = provVar.value

                    val keyName = "knode-tls-${KNodeCrypto.randomUUID()}"
                    val keyNamePtr = keyName.wcstr.getPointer(this)
                    val provNamePtr = MS_KEY_STORAGE_PROVIDER.wcstr.getPointer(this)
                    val ncBuf = allocArray<ByteVar>(SECBUFFER_SIZE)
                    writeSecBuffer(
                        ncBuf,
                        ((keyName.length + 1) * 2).toUInt(),
                        NCRYPTBUFFER_PKCS_KEY_NAME,
                        keyNamePtr
                    )
                    val ncDesc = allocArray<ByteVar>(SECBUFFER_DESC_SIZE)
                    writeSecBufferDesc(ncDesc, 1u, ncBuf)

                    val keyVar = alloc<COpaquePointerVar>()
                    val stKey = pkcs8Der.usePinned { kPin ->
                        fnNCryptImportKey(
                            hProv!!,
                            null,
                            NCRYPT_PKCS8_PRIVATE_KEY_BLOB.wcstr.ptr,
                            ncDesc,
                            keyVar.ptr,
                            kPin.addressOf(0),
                            pkcs8Der.size.toUInt(),
                            NCRYPT_OVERWRITE_KEY_FLAG
                        )
                    }
                    if (stKey != 0) throw KNodeException("NCryptImportKey failed: 0x${stKey.toUInt().toString(16)}", code = "ERR_TLS_KEY")
                    hKey = keyVar.value

                    // CRYPT_KEY_PROV_INFO (48 bytes on x64)
                    val kpi = ByteArray(48)
                    writePointer(kpi, 0, keyNamePtr.rawValue.toLong())
                    writePointer(kpi, 8, provNamePtr.rawValue.toLong())
                    kpi.usePinned { kpiPin ->
                        if (fnCertSetCertificateContextProperty(leaf, CERT_KEY_PROV_INFO_PROP_ID, 0u, kpiPin.addressOf(0)) == 0) {
                            throw Win32ErrorTranslator.toSystemException("CertSetCertificateContextProperty")
                        }
                    }
                }

                val ptrArrayBytes = ByteArray(8)
                writePointer(ptrArrayBytes, 0, leaf.rawValue.toLong())
                val arrayPin = ptrArrayBytes.pin()
                val res = ServerCertResources(store, leaf, hKey!!, hProv!!, arrayPin.addressOf(0))
                res.attachArrayPin(ptrArrayBytes, arrayPin)
                return res
            } catch (err: Throwable) {
                hKey?.let { fnNCryptFreeObject(it) }
                hProv?.let { fnNCryptFreeObject(it) }
                pLeafCert?.let { fnCertFreeCertificateContext(it) }
                fnCertCloseStore(store, 0u)
                throw err
            }
        }

        private fun queryStreamSizes(ctxt: SecHandleHolder): StreamSizes = memScoped {
            val buf = ByteArray(20)
            val rc = buf.usePinned { pin ->
                fnQueryContextAttributesW(ctxt.ptr(), SECPKG_ATTR_STREAM_SIZES, pin.addressOf(0))
            }
            if (rc != SEC_E_OK) {
                throw KNodeException("QueryContextAttributes(STREAM_SIZES) failed: 0x${rc.toUInt().toString(16)}", code = "ERR_TLS")
            }
            StreamSizes(
                cbHeader = readUInt32LE(buf, 0).toInt(),
                cbTrailer = readUInt32LE(buf, 4).toInt(),
                cbMaximumMessage = readUInt32LE(buf, 8).toInt()
            )
        }

        private fun queryRemoteCertDer(ctxt: SecHandleHolder): ByteArray? = memScoped {
            val certPtrVar = alloc<COpaquePointerVar>()
            val rc = fnQueryContextAttributesW(ctxt.ptr(), SECPKG_ATTR_REMOTE_CERT_CONTEXT, certPtrVar.ptr)
            if (rc != SEC_E_OK) return null
            val pCert = certPtrVar.value ?: return null
            try {
                val baseBytes = copyPointerBytes(pCert, 24)
                val encPtr = readPointer(baseBytes, 8) ?: return null
                val encLen = readUInt32LE(baseBytes, 16).toInt()
                if (encLen <= 0) return null
                copyPointerBytes(encPtr, encLen)
            } finally {
                fnCertFreeCertificateContext(pCert)
            }
        }

        private fun evaluateClientTrust(
            ctxt: SecHandleHolder,
            serverName: String,
            customCaDers: List<ByteArray>,
            rejectUnauthorized: Boolean
        ): Pair<Boolean, String?> = memScoped {
            if (customCaDers.isEmpty()) {
                return true to null
            }
            val certPtrVar = alloc<COpaquePointerVar>()
            if (fnQueryContextAttributesW(ctxt.ptr(), SECPKG_ATTR_REMOTE_CERT_CONTEXT, certPtrVar.ptr) != SEC_E_OK) {
                return false to "UNABLE_TO_VERIFY_LEAF_SIGNATURE"
            }
            val pPeer = certPtrVar.value ?: return false to "UNABLE_TO_VERIFY_LEAF_SIGNATURE"
            val caStore = fnCertOpenStore(CERT_STORE_PROV_MEMORY.toLong(), 0u, null, CERT_STORE_CREATE_NEW_FLAG, null)
                ?: return false to "ERR_TLS_CA_STORE"
            var hEngine: COpaquePointer? = null
            var pChain: COpaquePointer? = null
            try {
                for (caDer in customCaDers) {
                    caDer.usePinned { cPin ->
                        fnCertAddEncodedCertificateToStore(caStore, X509_PKCS7_ENCODING, cPin.addressOf(0), caDer.size.toUInt(), CERT_STORE_ADD_ALWAYS, null)
                    }
                }
                // CERT_CHAIN_ENGINE_CONFIG on x64 (cbSize=88, hExclusiveRoot at offset 64)
                val cfg = ByteArray(88)
                writeUInt32LE(cfg, 0, 88u)
                writePointer(cfg, 64, caStore.rawValue.toLong())
                val engVar = alloc<COpaquePointerVar>()
                val okEng = cfg.usePinned { pin -> fnCertCreateCertificateChainEngine(pin.addressOf(0), engVar.ptr) }
                if (okEng == 0) return false to "ERR_TLS_CHAIN_ENGINE"
                hEngine = engVar.value

                // CERT_CHAIN_PARA on x64 (cbSize=32, zeroed usage match)
                val chainPara = ByteArray(32)
                writeUInt32LE(chainPara, 0, 32u)
                val chainVar = alloc<COpaquePointerVar>()
                val okChain = chainPara.usePinned { pin ->
                    fnCertGetCertificateChain(hEngine, pPeer, null, caStore, pin.addressOf(0), 0u, null, chainVar.ptr)
                }
                if (okChain == 0) return false to "UNABLE_TO_VERIFY_LEAF_SIGNATURE"
                pChain = chainVar.value
                val hdr = copyPointerBytes(pChain!!, 16)
                val dwErrorStatus = readUInt32LE(hdr, 4)
                if (dwErrorStatus == 0u) {
                    val peerDer = queryRemoteCertDer(ctxt)
                    if (peerDer != null && hostnameMatchesCert(peerDer, serverName)) {
                        return true to null
                    }
                    return if (!rejectUnauthorized) true to null else false to "ERR_TLS_CERT_ALTNAME_INVALID"
                }
                return false to "DEPTH_ZERO_SELF_SIGNED_CERT (0x${dwErrorStatus.toString(16)})"
            } finally {
                pChain?.let { fnCertFreeCertificateChain(it) }
                hEngine?.let { fnCertFreeCertificateChainEngine(it) }
                fnCertCloseStore(caStore, 0u)
                fnCertFreeCertificateContext(pPeer)
            }
        }

        private fun hostnameMatchesCert(certDer: ByteArray, host: String): Boolean {
            val parsed = PemCertParser.decodePeerCertificateDer(certDer, detailed = false)
            val cleanHost = host.lowercase()
            val san = parsed.subjectAltName
            if (san != null) {
                for (entry in san.split(",")) {
                    val trimmed = entry.trim()
                    val v = trimmed.substringAfter(':').trim().lowercase()
                    if (v == cleanHost) return true
                    if (v.startsWith("*.") && cleanHost.endsWith(v.substring(1))) return true
                }
                return false
            }
            val cn = parsed.subject["CN"]?.lowercase() ?: return true
            return cn == cleanHost
        }

        private fun queryAlpn(ctxt: SecHandleHolder): String? {
            val buf = ByteArray(268)
            val rc = buf.usePinned { pin ->
                fnQueryContextAttributesW(ctxt.ptr(), SECPKG_ATTR_APPLICATION_PROTOCOL, pin.addressOf(0))
            }
            if (rc != SEC_E_OK) return null
            val status = readUInt32LE(buf, 0)
            if (status != 1u) return null
            val len = buf[8].toInt() and 0xFF
            if (len <= 0 || 9 + len > buf.size) return null
            return buf.copyOfRange(9, 9 + len).decodeToString()
        }

        private fun queryConnInfo(ctxt: SecHandleHolder): Pair<String?, String?> {
            val buf = ByteArray(32)
            val rc = buf.usePinned { pin ->
                fnQueryContextAttributesW(ctxt.ptr(), SECPKG_ATTR_CONNECTION_INFO, pin.addressOf(0))
            }
            if (rc != SEC_E_OK) return null to null
            val protoBits = readUInt32LE(buf, 4)
            val proto = when {
                (protoBits and 0x3000u) != 0u -> "TLSv1.3"
                (protoBits and 0x0C00u) != 0u -> "TLSv1.2"
                (protoBits and 0x0300u) != 0u -> "TLSv1.1"
                else -> "TLSv1.2"
            }
            return proto to "SCHANNEL_AEAD"
        }

        private fun encodeAlpnSecBufferPayload(protocols: List<String>): ByteArray {
            val encoded = encodeAlpnBytes(protocols)
            // [ProtocolListsSize (4)] [ProtoNegoExt=2 (4)] [ProtocolListSize (2)] [bytes...]
            val totalAfter4 = 4 + 2 + encoded.size
            val out = ByteArray(4 + totalAfter4)
            writeUInt32LE(out, 0, totalAfter4.toUInt())
            writeUInt32LE(out, 4, 2u) // ALPN
            out[8] = (encoded.size and 0xFF).toByte()
            out[9] = ((encoded.size ushr 8) and 0xFF).toByte()
            encoded.copyInto(out, 10)
            return out
        }

        private fun encodeAlpnServerPayload(protocols: List<String>): ByteArray =
            encodeAlpnSecBufferPayload(protocols)

        private fun encodeAlpnBytes(protocols: List<String>): ByteArray {
            val parts = protocols.map { it.encodeToByteArray() }.filter { it.isNotEmpty() && it.size < 255 }
            val total = parts.sumOf { 1 + it.size }
            val out = ByteArray(total)
            var pos = 0
            for (p in parts) {
                out[pos++] = p.size.toByte()
                p.copyInto(out, pos)
                pos += p.size
            }
            return out
        }

        private fun writeSecBufferDesc(descPtr: CPointer<ByteVar>, count: UInt, bufsPtr: COpaquePointer) {
            writePointerToPtr(descPtr, 0, SECBUFFER_VERSION.toLong())
            writeUInt32ToPtr(descPtr, 0, SECBUFFER_VERSION)
            writeUInt32ToPtr(descPtr, 4, count)
            writePointerToPtr(descPtr, 8, bufsPtr.rawValue.toLong())
        }

        private fun writeSecBuffer(bufPtr: CPointer<ByteVar>, size: UInt, type: UInt, dataPtr: COpaquePointer?, index: Int = 0) {
            val base = index * SECBUFFER_SIZE
            writeUInt32ToPtr(bufPtr, base, size)
            writeUInt32ToPtr(bufPtr, base + 4, type)
            writePointerToPtr(bufPtr, base + 8, dataPtr?.rawValue?.toLong() ?: 0L)
        }

        private fun readSecBufferBytes(bufPtr: CPointer<ByteVar>, freeAfterRead: Boolean): ByteArray? {
            val len = readUInt32FromPtr(bufPtr, 0).toInt()
            val ptrVal = readPointerFromPtr(bufPtr, 8)
            val data = if (ptrVal != null && len > 0) copyPointerBytes(ptrVal, len) else null
            if (freeAfterRead && ptrVal != null) {
                fnFreeContextBuffer(ptrVal)
            }
            return data
        }

        private fun findExtraBytes(inRaw: ByteArray, bufsPtr: CPointer<ByteVar>, count: Int): ByteArray? {
            for (i in 0 until count) {
                val base = i * SECBUFFER_SIZE
                val type = readUInt32FromPtr(bufsPtr, base + 4)
                val size = readUInt32FromPtr(bufsPtr, base).toInt()
                if (type == SECBUFFER_EXTRA && size > 0 && size <= inRaw.size) {
                    return inRaw.copyOfRange(inRaw.size - size, inRaw.size)
                }
            }
            return null
        }

        private fun copyPointerBytes(ptr: COpaquePointer, size: Int): ByteArray {
            val bytes = ByteArray(size)
            val src = ptr.reinterpret<ByteVar>()
            for (i in 0 until size) bytes[i] = src[i]
            return bytes
        }

        private fun writeUInt32ToPtr(ptr: CPointer<ByteVar>, offset: Int, value: UInt) {
            ptr[offset] = (value and 0xFFu).toByte()
            ptr[offset + 1] = ((value shr 8) and 0xFFu).toByte()
            ptr[offset + 2] = ((value shr 16) and 0xFFu).toByte()
            ptr[offset + 3] = ((value shr 24) and 0xFFu).toByte()
        }

        private fun readUInt32FromPtr(ptr: CPointer<ByteVar>, offset: Int): UInt =
            (ptr[offset].toUInt() and 0xFFu) or
                ((ptr[offset + 1].toUInt() and 0xFFu) shl 8) or
                ((ptr[offset + 2].toUInt() and 0xFFu) shl 16) or
                ((ptr[offset + 3].toUInt() and 0xFFu) shl 24)

        private fun writePointerToPtr(ptr: CPointer<ByteVar>, offset: Int, addr: Long) {
            for (i in 0 until 8) ptr[offset + i] = ((addr ushr (i * 8)) and 0xFFL).toByte()
        }

        private fun readPointerFromPtr(ptr: CPointer<ByteVar>, offset: Int): COpaquePointer? {
            var acc = 0L
            for (i in 0 until 8) acc = acc or ((ptr[offset + i].toLong() and 0xFFL) shl (i * 8))
            return if (acc == 0L) null else kotlinx.cinterop.interpretCPointer<ByteVar>(kotlinx.cinterop.nativeNullPtr + acc)
        }

        private fun readUInt32LE(buf: CPointer<ByteVar>, offset: Int): UInt = readUInt32FromPtr(buf, offset)
        private fun readPointer(buf: CPointer<ByteVar>, offset: Int): COpaquePointer? = readPointerFromPtr(buf, offset)

        private fun writeUInt32LE(buf: ByteArray, offset: Int, value: UInt) {
            buf[offset] = (value and 0xFFu).toByte()
            buf[offset + 1] = ((value shr 8) and 0xFFu).toByte()
            buf[offset + 2] = ((value shr 16) and 0xFFu).toByte()
            buf[offset + 3] = ((value shr 24) and 0xFFu).toByte()
        }

        private fun readUInt32LE(buf: ByteArray, offset: Int): UInt =
            (buf[offset].toUInt() and 0xFFu) or
                ((buf[offset + 1].toUInt() and 0xFFu) shl 8) or
                ((buf[offset + 2].toUInt() and 0xFFu) shl 16) or
                ((buf[offset + 3].toUInt() and 0xFFu) shl 24)

        private fun writePointer(buf: ByteArray, offset: Int, addr: Long) {
            for (i in 0 until 8) buf[offset + i] = ((addr ushr (i * 8)) and 0xFFL).toByte()
        }

        private fun readPointer(buf: ByteArray, offset: Int): COpaquePointer? {
            var acc = 0L
            for (i in 0 until 8) acc = acc or ((buf[offset + i].toLong() and 0xFFL) shl (i * 8))
            return if (acc == 0L) null else kotlinx.cinterop.interpretCPointer<ByteVar>(kotlinx.cinterop.nativeNullPtr + acc)
        }
    }
}
