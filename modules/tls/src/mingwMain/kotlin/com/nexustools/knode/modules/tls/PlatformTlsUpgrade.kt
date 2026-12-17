@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.tls

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.modules.stream.Duplex
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.cinterop.invoke

internal actual object PlatformTlsUpgrade {
    actual fun upgradeClient(
        socket: KNodeDuplex,
        initialBufferedBytes: ByteArray,
        tlsOptions: KNodeTlsConnectOptions,
        eventLoop: KNodeEventLoop
    ): KNodePromise<KNodeDuplex> {
        PlatformTls.ensureWsaInitialized()
        val serverName = tlsOptions.servername?.takeIf { it.isNotEmpty() } ?: tlsOptions.host
        val customCaDers = PlatformTls.parseCertList(tlsOptions.ca)
        val credHandle = try {
            PlatformTls.acquireClientCredHandle(
                minVersion = tlsOptions.minVersion,
                maxVersion = tlsOptions.maxVersion,
                rejectUnauthorized = tlsOptions.rejectUnauthorized,
                hasCustomCa = customCaDers.isNotEmpty()
            )
        } catch (err: Throwable) {
            return KNodePromise.reject(err, eventLoop)
        }
        return SchannelDuplex(
            transport = socket,
            isServer = false,
            credHandle = credHandle,
            certResources = null,
            serverName = serverName,
            alpnProtocols = tlsOptions.alpnProtocols,
            customCaDers = customCaDers,
            requestCert = false,
            rejectUnauthorized = tlsOptions.rejectUnauthorized,
            initialBufferedBytes = initialBufferedBytes,
            eventLoop = eventLoop
        ).startHandshake()
    }

    actual fun upgradeServer(
        socket: KNodeDuplex,
        initialBufferedBytes: ByteArray,
        tlsOptions: KNodeTlsOptions,
        eventLoop: KNodeEventLoop
    ): KNodePromise<KNodeDuplex> {
        PlatformTls.ensureWsaInitialized()
        val certResources = try {
            PlatformTls.createServerCertResources(tlsOptions)
        } catch (err: Throwable) {
            return KNodePromise.reject(err, eventLoop)
        }
        val credHandle = try {
            PlatformTls.acquireServerCredHandle(
                certResources = certResources,
                minVersion = tlsOptions.minVersion,
                maxVersion = tlsOptions.maxVersion,
                manualValidation = tlsOptions.requestCert
            )
        } catch (err: Throwable) {
            certResources.release()
            return KNodePromise.reject(err, eventLoop)
        }
        return SchannelDuplex(
            transport = socket,
            isServer = true,
            credHandle = credHandle,
            certResources = certResources,
            serverName = null,
            alpnProtocols = tlsOptions.alpnProtocols,
            customCaDers = PlatformTls.parseCertList(tlsOptions.ca),
            requestCert = tlsOptions.requestCert,
            rejectUnauthorized = tlsOptions.rejectUnauthorized,
            initialBufferedBytes = initialBufferedBytes,
            eventLoop = eventLoop
        ).startHandshake()
    }

    private class SchannelDuplex(
        private val transport: KNodeDuplex,
        private val isServer: Boolean,
        private val credHandle: PlatformTls.SecHandleHolder,
        private val certResources: PlatformTls.ServerCertResources?,
        private val serverName: String?,
        private val alpnProtocols: List<String>,
        private val customCaDers: List<ByteArray>,
        private val requestCert: Boolean,
        private val rejectUnauthorized: Boolean,
        initialBufferedBytes: ByteArray,
        private val eventLoop: KNodeEventLoop
    ) : Duplex(KNodeStreamOptions(autoDestroy = false), allowHalfOpen = transport.allowHalfOpen) {
        private val stateLock = KNodePlatformLock()
        private val handshakeResolvers = KNodePromise.withResolvers<KNodeDuplex>(eventLoop)
        private val disposables = mutableListOf<KNodeDisposable>()

        private var ctxtHandle: PlatformTls.SecHandleHolder? = null
        private var streamSizes: PlatformTls.StreamSizes? = null
        private val rxStash = PlatformTls.ByteArrayList()
        private var firstRound = true
        private var handshakeComplete = false
        private var transportEnded = false
        private var transportClosed = false
        private var eofPushed = false
        private var disposed = false
        private var activeOps = 0
        private var freed = false
        private var pendingDisposeOnFinalize = false

        init {
            if (initialBufferedBytes.isNotEmpty()) {
                rxStash.addAll(initialBufferedBytes)
            }
        }

        fun startHandshake(): KNodePromise<KNodeDuplex> {
            disposables.add(transport.onData { buf -> onEncryptedBytes(buf.toByteArray()) })
            disposables.add(transport.onEnd { onTransportEnd() })
            disposables.add(transport.onError { err -> failStream(err) })
            disposables.add(transport.onClose { onTransportClose() })
            disposables.add(onFinish {
                val shouldDispose = stateLock.withLock {
                    if (pendingDisposeOnFinalize && !disposed) {
                        pendingDisposeOnFinalize = false
                        true
                    } else {
                        false
                    }
                }
                if (shouldDispose) {
                    dispose()
                }
            })
            transport.resume()
            pump()
            return handshakeResolvers.promise
        }

        private fun acquireOp(): Boolean = stateLock.withLock {
            if (disposed) false else {
                activeOps++
                true
            }
        }

        private fun releaseOp() {
            val doFree = stateLock.withLock {
                if (activeOps > 0) activeOps--
                if (disposed && activeOps == 0 && !freed) {
                    freed = true
                    true
                } else {
                    false
                }
            }
            if (doFree) {
                freeNativeResources()
            }
        }

        private fun freeNativeResources() {
            ctxtHandle?.let {
                PlatformTls.fnDeleteSecurityContext(it.ptr())
                it.freePin()
            }
            ctxtHandle = null
            PlatformTls.fnFreeCredentialsHandle(credHandle.ptr())
            credHandle.freePin()
            certResources?.release()
        }

        private fun onEncryptedBytes(bytes: ByteArray) {
            if (bytes.isEmpty() || !acquireOp()) return
            try {
                stateLock.withLock {
                    if (!disposed) rxStash.addAll(bytes)
                }
            } finally {
                releaseOp()
            }
            pump()
        }

        private fun onTransportEnd() {
            if (!acquireOp()) return
            try {
                stateLock.withLock { transportEnded = true }
            } finally {
                releaseOp()
            }
            pump()
        }

        private fun onTransportClose() {
            val pendingHandshake = stateLock.withLock {
                transportClosed = true
                !handshakeComplete && !disposed
            }
            if (pendingHandshake) {
                failStream(KNodeException("Underlying socket closed during TLS upgrade", code = "ECONNRESET"))
                return
            }
            val (pushEofNow, disposeNow) = stateLock.withLock {
                if (disposed) {
                    false to false
                } else {
                    val emitEof = if (!eofPushed) {
                        eofPushed = true
                        true
                    } else {
                        false
                    }
                    val finalizing = !isWritable && !isFinished
                    if (finalizing) {
                        pendingDisposeOnFinalize = true
                    }
                    emitEof to !finalizing
                }
            }
            if (pushEofNow) {
                push(null)
            }
            if (disposeNow) {
                dispose()
            }
        }

        private fun pump() {
            if (!acquireOp()) return
            val netOut = mutableListOf<ByteArray>()
            val plainOut = mutableListOf<ByteArray>()
            var notifyHandshake = false
            var pushEof = false

            try {
                try {
                    stateLock.withLock {
                        if (!disposed) {
                            while (!handshakeComplete && !disposed) {
                                val step = if (isServer) {
                                    if (rxStash.isEmpty) break
                                    val reqFlags = PlatformTls.ASC_REQ_SEQUENCE_DETECT or
                                        PlatformTls.ASC_REQ_REPLAY_DETECT or
                                        PlatformTls.ASC_REQ_CONFIDENTIALITY or
                                        PlatformTls.ASC_REQ_ALLOCATE_MEMORY or
                                        PlatformTls.ASC_REQ_STREAM or
                                        (if (requestCert) PlatformTls.ASC_REQ_MUTUAL_AUTH else 0u)
                                    PlatformTls.stepServerHandshake(
                                        credHandle = credHandle,
                                        curCtxt = ctxtHandle,
                                        alpnProtocols = alpnProtocols,
                                        firstRound = firstRound,
                                        reqFlags = reqFlags,
                                        inRaw = rxStash.toByteArray()
                                    )
                                } else {
                                    if (!firstRound && rxStash.isEmpty) break
                                    val reqFlags = PlatformTls.ISC_REQ_SEQUENCE_DETECT or
                                        PlatformTls.ISC_REQ_REPLAY_DETECT or
                                        PlatformTls.ISC_REQ_CONFIDENTIALITY or
                                        PlatformTls.ISC_REQ_ALLOCATE_MEMORY or
                                        PlatformTls.ISC_REQ_STREAM or
                                        (if (!rejectUnauthorized || customCaDers.isNotEmpty()) PlatformTls.ISC_REQ_MANUAL_CRED_VALIDATION else 0u)
                                    PlatformTls.stepClientHandshake(
                                        credHandle = credHandle,
                                        curCtxt = ctxtHandle,
                                        serverName = serverName ?: "",
                                        alpnProtocols = alpnProtocols,
                                        firstRound = firstRound,
                                        reqFlags = reqFlags,
                                        inRaw = rxStash.toByteArray()
                                    )
                                }
                                if (ctxtHandle == null && step.newCtxt != null) {
                                    ctxtHandle = step.newCtxt
                                }
                                if (step.status != PlatformTls.SEC_E_INCOMPLETE_MESSAGE) {
                                    firstRound = false
                                }
                                val tok = step.outToken
                                if (tok != null && tok.isNotEmpty()) {
                                    netOut.add(tok)
                                }
                                when (step.status) {
                                    PlatformTls.SEC_E_OK -> {
                                        rxStash.clear()
                                        if (step.extra != null) rxStash.addAll(step.extra)
                                        val activeCtxt = ctxtHandle
                                            ?: throw KNodeException("TLS context missing", code = "ERR_TLS_HANDSHAKE")
                                        verifyHandshakeTrust(activeCtxt)
                                        streamSizes = PlatformTls.queryStreamSizes(activeCtxt)
                                        handshakeComplete = true
                                        notifyHandshake = true
                                    }
                                    PlatformTls.SEC_I_CONTINUE_NEEDED,
                                    PlatformTls.SEC_I_INCOMPLETE_CREDENTIALS -> {
                                        rxStash.clear()
                                        if (step.extra != null) rxStash.addAll(step.extra)
                                        if (rxStash.isEmpty) break
                                    }
                                    PlatformTls.SEC_E_INCOMPLETE_MESSAGE -> {
                                        if (transportEnded) {
                                            throw KNodeException("TLS handshake EOF before completion", code = "ECONNRESET")
                                        }
                                        break
                                    }
                                    else -> throw KNodeException(
                                        "Schannel handshake failed: 0x${step.status.toUInt().toString(16)}",
                                        code = "ERR_TLS_HANDSHAKE"
                                    )
                                }
                            }
                            if (!handshakeComplete && transportEnded && rxStash.isEmpty) {
                                throw KNodeException("TLS handshake EOF before completion", code = "ECONNRESET")
                            }
                            if (handshakeComplete) {
                                val activeCtxt = ctxtHandle!!
                                while (!rxStash.isEmpty) {
                                    val dec = PlatformTls.decryptOneRecord(activeCtxt, rxStash.toByteArray())
                                    when (dec.kind) {
                                        PlatformTls.DecryptKind.OK -> {
                                            rxStash.clear()
                                            if (dec.extra != null) rxStash.addAll(dec.extra)
                                            if (dec.plain != null && dec.plain.isNotEmpty()) {
                                                plainOut.add(dec.plain)
                                            }
                                        }
                                        PlatformTls.DecryptKind.INCOMPLETE -> break
                                        PlatformTls.DecryptKind.CONTEXT_EXPIRED -> {
                                            rxStash.clear()
                                            if (!eofPushed) {
                                                eofPushed = true
                                                pushEof = true
                                            }
                                            break
                                        }
                                        PlatformTls.DecryptKind.RENEGOTIATE -> {
                                            rxStash.clear()
                                            if (dec.extra != null) rxStash.addAll(dec.extra)
                                        }
                                    }
                                }
                                if (transportEnded && rxStash.isEmpty && !eofPushed) {
                                    eofPushed = true
                                    pushEof = true
                                }
                            }
                        }
                    }
                } finally {
                    releaseOp()
                }
                for (pkt in netOut) {
                    if (pkt.isNotEmpty()) {
                        transport.write(KNodeBuffer.wrap(pkt))
                    }
                }
            } catch (err: Throwable) {
                failStream(err)
                return
            }

            if (notifyHandshake) {
                handshakeResolvers.resolve(this)
            }
            for (chunk in plainOut) {
                push(KNodeBuffer.from(chunk))
            }
            if (pushEof) {
                push(null)
            }
        }

        private fun verifyHandshakeTrust(ctxt: PlatformTls.SecHandleHolder) {
            if (!isServer) {
                if (rejectUnauthorized) {
                    val (ok, reason) = PlatformTls.evaluateCertificateTrust(
                        ctxt = ctxt,
                        serverName = serverName,
                        customCaDers = customCaDers,
                        isServerAuth = true
                    )
                    if (!ok) {
                        throw KNodeException("TLS certificate verification failed: $reason", code = "DEPTH_ZERO_SELF_SIGNED_CERT")
                    }
                }
            } else if (requestCert && rejectUnauthorized) {
                val peerDer = PlatformTls.queryRemoteCertDer(ctxt)
                    ?: throw KNodeException("Client certificate required", code = "ERR_TLS_CERT_MISSING")
                if (peerDer.isEmpty()) {
                    throw KNodeException("Client certificate required", code = "ERR_TLS_CERT_MISSING")
                }
                val (ok, reason) = PlatformTls.evaluateCertificateTrust(
                    ctxt = ctxt,
                    serverName = null,
                    customCaDers = customCaDers,
                    isServerAuth = false
                )
                if (!ok) {
                    throw KNodeException("Client certificate verification failed: $reason", code = "DEPTH_ZERO_SELF_SIGNED_CERT")
                }
            }
        }

        override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> {
            val raw = chunk.toByteArray()
            if (raw.isEmpty()) return KNodePromise.resolve(Unit, eventLoop)
            if (!acquireOp()) {
                return KNodePromise.reject(KNodeException("TLS upgraded stream closed", code = "ERR_STREAM_DESTROYED"), eventLoop)
            }
            val packets = mutableListOf<ByteArray>()
            try {
                try {
                    stateLock.withLock {
                        if (disposed) {
                            throw KNodeException("TLS upgraded stream closed", code = "ERR_STREAM_DESTROYED")
                        }
                        val ctxt = ctxtHandle
                            ?: throw KNodeException("TLS context missing", code = "ERR_TLS_WRITE")
                        val sizes = streamSizes
                            ?: throw KNodeException("TLS stream sizes missing", code = "ERR_TLS_WRITE")
                        val maxMsg = sizes.cbMaximumMessage.coerceAtLeast(1024)
                        var off = 0
                        while (off < raw.size) {
                            val len = minOf(maxMsg, raw.size - off)
                            packets.add(PlatformTls.encryptRecord(ctxt, sizes, raw, off, len))
                            off += len
                        }
                    }
                } finally {
                    releaseOp()
                }
            } catch (err: Throwable) {
                return KNodePromise.reject(err, eventLoop)
            }
            return writePackets(packets)
        }

        private fun writePackets(packets: List<ByteArray>): KNodePromise<Unit> {
            var needFlush = false
            for (pkt in packets) {
                if (pkt.isNotEmpty()) {
                    try {
                        if (!transport.write(KNodeBuffer.wrap(pkt))) {
                            needFlush = true
                        }
                    } catch (err: Throwable) {
                        return KNodePromise.reject(err, eventLoop)
                    }
                }
            }
            return if (needFlush) transport.flush() else KNodePromise.resolve(Unit, eventLoop)
        }

        override fun finalWrite(): KNodePromise<Unit> {
            if (!acquireOp()) return KNodePromise.resolve(Unit, eventLoop)
            val shutdownPackets = mutableListOf<ByteArray>()
            try {
                try {
                    stateLock.withLock {
                        val ctxt = ctxtHandle
                        if (!disposed && ctxt != null) {
                            PlatformTls.buildShutdownToken(credHandle, ctxt)?.let {
                                if (it.isNotEmpty()) shutdownPackets.add(it)
                            }
                        }
                    }
                } finally {
                    releaseOp()
                }
            } catch (err: Throwable) {
                return KNodePromise.reject(err, eventLoop)
            }
            if (stateLock.withLock { transportClosed } || transport.isDisposed) {
                return KNodePromise.resolve(Unit, eventLoop)
            }
            return writePackets(shutdownPackets).thenCompose {
                if (stateLock.withLock { transportClosed } || transport.isDisposed) {
                    KNodePromise.resolve(Unit, eventLoop)
                } else {
                    transport.end()
                }
            }.catchCompose { err ->
                if (stateLock.withLock { transportClosed } || transport.isDisposed) {
                    KNodePromise.resolve(Unit, eventLoop)
                } else {
                    KNodePromise.reject(err, eventLoop)
                }
            }
        }

        private fun failStream(err: Throwable) {
            val shouldRejectHandshake = stateLock.withLock {
                if (disposed) null else !handshakeComplete
            } ?: return
            disposeResources()
            if (shouldRejectHandshake) {
                handshakeResolvers.reject(err)
            }
            destroyStream(err)
        }

        private fun disposeResources() {
            val (toDispose, freeNow) = stateLock.withLock {
                if (disposed) {
                    null to false
                } else {
                    disposed = true
                    val copy = disposables.toList()
                    disposables.clear()
                    val freeImmediate = activeOps == 0 && !freed
                    if (freeImmediate) freed = true
                    copy to freeImmediate
                }
            }
            if (toDispose == null) return
            for (d in toDispose) d.dispose()
            if (freeNow) {
                freeNativeResources()
            }
        }

        override fun dispose() {
            disposeResources()
            super.dispose()
            transport.close()
        }
    }
}
