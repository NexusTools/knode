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
import com.nexustools.knode.promise.KNodePromiseResolvers
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.StableRef
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.invoke
import kotlinx.cinterop.usePinned

internal actual object PlatformTlsUpgrade {
    actual fun upgradeClient(
        socket: KNodeDuplex,
        initialBufferedBytes: ByteArray,
        tlsOptions: KNodeTlsConnectOptions,
        eventLoop: KNodeEventLoop
    ): KNodePromise<KNodeDuplex> {
        PlatformTls.ensureOpenSslInit()
        var ctx: COpaquePointer? = null
        var ssl: COpaquePointer? = null
        var rbio: COpaquePointer? = null
        var wbio: COpaquePointer? = null
        try {
            ctx = PlatformTls.fnSslCtxNew(PlatformTls.fnTlsClientMethod())
                ?: throw KNodeException("SSL_CTX_new failed", code = "ERR_TLS_CTX")
            PlatformTls.applyProtocolBounds(ctx, tlsOptions.minVersion, tlsOptions.maxVersion)
            PlatformTls.configureCustomCa(ctx, tlsOptions.ca)
            PlatformTls.configureClientCertAndKey(ctx, tlsOptions.cert, tlsOptions.key)
            val verifyMode = if (tlsOptions.rejectUnauthorized) PlatformTls.SSL_VERIFY_PEER else PlatformTls.SSL_VERIFY_NONE
            PlatformTls.fnSslCtxSetVerify(ctx, verifyMode, null)
            if (tlsOptions.alpnProtocols.isNotEmpty()) {
                val wire = PlatformTls.encodeAlpnWire(tlsOptions.alpnProtocols)
                wire.usePinned { wPin ->
                    PlatformTls.fnSslCtxSetAlpnProtos(ctx, wPin.addressOf(0), wire.size.toUInt())
                }
            }
            ssl = PlatformTls.fnSslNew(ctx) ?: throw KNodeException("SSL_new failed", code = "ERR_TLS_NEW")
            rbio = PlatformTls.fnBioNew(PlatformTls.fnBioSMem())
                ?: throw KNodeException("BIO_new(rbio) failed", code = "ERR_TLS_NEW")
            wbio = PlatformTls.fnBioNew(PlatformTls.fnBioSMem())
                ?: throw KNodeException("BIO_new(wbio) failed", code = "ERR_TLS_NEW")
            val attachedRbio = rbio!!
            val attachedWbio = wbio!!
            PlatformTls.fnSslSetBio(ssl, attachedRbio, attachedWbio)
            rbio = null
            wbio = null
            PlatformTls.configureClientVerification(ssl, tlsOptions.host, tlsOptions.servername, tlsOptions.rejectUnauthorized)
            PlatformTls.fnSslSetConnectState(ssl)
            return OpenSslMemoryBioDuplex(
                transport = socket,
                ctx = ctx,
                ssl = ssl,
                rbio = attachedRbio,
                wbio = attachedWbio,
                alpnHolder = null,
                isServer = false,
                rejectUnauthorized = tlsOptions.rejectUnauthorized,
                initialBufferedBytes = initialBufferedBytes,
                eventLoop = eventLoop
            ).startHandshake()
        } catch (err: Throwable) {
            rbio?.let { PlatformTls.fnBioFree(it) }
            wbio?.let { PlatformTls.fnBioFree(it) }
            ssl?.let { PlatformTls.fnSslFree(it) }
            ctx?.let { PlatformTls.fnSslCtxFree(it) }
            return KNodePromise.reject(err, eventLoop)
        }
    }

    actual fun upgradeServer(
        socket: KNodeDuplex,
        initialBufferedBytes: ByteArray,
        tlsOptions: KNodeTlsOptions,
        eventLoop: KNodeEventLoop
    ): KNodePromise<KNodeDuplex> {
        PlatformTls.ensureOpenSslInit()
        var ctx: COpaquePointer? = null
        var ssl: COpaquePointer? = null
        var rbio: COpaquePointer? = null
        var wbio: COpaquePointer? = null
        var alpnHolder: StableRef<ByteArray>? = null
        try {
            ctx = PlatformTls.fnSslCtxNew(PlatformTls.fnTlsServerMethod())
                ?: throw KNodeException("SSL_CTX_new failed", code = "ERR_TLS_CTX")
            PlatformTls.applyProtocolBounds(ctx, tlsOptions.minVersion, tlsOptions.maxVersion)
            PlatformTls.configureCustomCa(ctx, tlsOptions.ca)
            PlatformTls.configureServerVerify(ctx, tlsOptions)
            PlatformTls.loadServerCredentials(ctx, tlsOptions)
            if (tlsOptions.alpnProtocols.isNotEmpty()) {
                val wire = PlatformTls.encodeAlpnWire(tlsOptions.alpnProtocols)
                val ref = StableRef.create(wire)
                alpnHolder = ref
                PlatformTls.fnSslCtxSetAlpnSelectCb(ctx, PlatformTls.alpnSelectCallback, ref.asCPointer())
            }
            ssl = PlatformTls.fnSslNew(ctx) ?: throw KNodeException("SSL_new failed", code = "ERR_TLS_NEW")
            rbio = PlatformTls.fnBioNew(PlatformTls.fnBioSMem())
                ?: throw KNodeException("BIO_new(rbio) failed", code = "ERR_TLS_NEW")
            wbio = PlatformTls.fnBioNew(PlatformTls.fnBioSMem())
                ?: throw KNodeException("BIO_new(wbio) failed", code = "ERR_TLS_NEW")
            val attachedRbio = rbio!!
            val attachedWbio = wbio!!
            PlatformTls.fnSslSetBio(ssl, attachedRbio, attachedWbio)
            rbio = null
            wbio = null
            PlatformTls.fnSslSetAcceptState(ssl)
            return OpenSslMemoryBioDuplex(
                transport = socket,
                ctx = ctx,
                ssl = ssl,
                rbio = attachedRbio,
                wbio = attachedWbio,
                alpnHolder = alpnHolder,
                isServer = true,
                rejectUnauthorized = tlsOptions.rejectUnauthorized,
                initialBufferedBytes = initialBufferedBytes,
                eventLoop = eventLoop
            ).startHandshake()
        } catch (err: Throwable) {
            alpnHolder?.dispose()
            rbio?.let { PlatformTls.fnBioFree(it) }
            wbio?.let { PlatformTls.fnBioFree(it) }
            ssl?.let { PlatformTls.fnSslFree(it) }
            ctx?.let { PlatformTls.fnSslCtxFree(it) }
            return KNodePromise.reject(err, eventLoop)
        }
    }

    private class OpenSslMemoryBioDuplex(
        private val transport: KNodeDuplex,
        private val ctx: COpaquePointer,
        private val ssl: COpaquePointer,
        private val rbio: COpaquePointer,
        private val wbio: COpaquePointer,
        private val alpnHolder: StableRef<ByteArray>?,
        private val isServer: Boolean,
        private val rejectUnauthorized: Boolean,
        initialBufferedBytes: ByteArray,
        private val eventLoop: KNodeEventLoop
    ) : Duplex(KNodeStreamOptions(autoDestroy = false), allowHalfOpen = transport.allowHalfOpen) {
        private sealed interface WireOp {
            class Data(val bytes: ByteArray, val done: KNodePromiseResolvers<Unit>? = null) : WireOp
            class End(val done: KNodePromiseResolvers<Unit>) : WireOp
        }

        private val stateLock = KNodePlatformLock()
        private val handshakeResolvers = KNodePromise.withResolvers<KNodeDuplex>(eventLoop)
        private val disposables = mutableListOf<KNodeDisposable>()
        private val pendingWireOps = ArrayDeque<WireOp>()
        private var drainingWire = false

        private var activeOps = 0
        private var disposed = false
        private var freed = false
        private var handshakeComplete = false
        private var transportEnded = false
        private var transportClosed = false
        private var eofPushed = false
        private var pendingDisposeOnFinalize = false
        private val initialBytes = initialBufferedBytes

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
            if (initialBytes.isNotEmpty() && acquireOp()) {
                try {
                    writeToRbio(initialBytes)
                } finally {
                    releaseOp()
                }
            }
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
            PlatformTls.fnSslFree(ssl)
            PlatformTls.fnSslCtxFree(ctx)
            alpnHolder?.dispose()
        }

        private fun writeToRbio(bytes: ByteArray) {
            if (bytes.isEmpty()) return
            bytes.usePinned { pin ->
                PlatformTls.fnBioWrite(rbio, pin.addressOf(0), bytes.size)
            }
        }

        private fun drainWbioIntoQueueLocked(done: KNodePromiseResolvers<Unit>? = null) {
            var lastChunk: ByteArray? = null
            while (true) {
                val pending = PlatformTls.fnBioCtrl(wbio, PlatformTls.BIO_CTRL_PENDING, 0L, null).toInt()
                if (pending <= 0) break
                val buf = ByteArray(pending)
                val n = buf.usePinned { pin -> PlatformTls.fnBioRead(wbio, pin.addressOf(0), pending) }
                if (n <= 0) break
                lastChunk?.let { pendingWireOps.addLast(WireOp.Data(it, null)) }
                lastChunk = if (n == pending) buf else buf.copyOf(n)
            }
            if (lastChunk != null) {
                pendingWireOps.addLast(WireOp.Data(lastChunk, done))
            } else if (done != null) {
                pendingWireOps.addLast(WireOp.Data(ByteArray(0), done))
            }
        }

        private fun drainWireQueue(failOnError: Boolean = true) {
            val acquired = stateLock.withLock {
                if (drainingWire) false else {
                    drainingWire = true
                    true
                }
            }
            if (!acquired) return
            try {
                while (true) {
                    val op = stateLock.withLock {
                        if (pendingWireOps.isEmpty()) {
                            drainingWire = false
                            null
                        } else {
                            pendingWireOps.removeFirst()
                        }
                    } ?: return
                    when (op) {
                        is WireOp.Data -> {
                            val closed = stateLock.withLock { transportClosed || disposed }
                            if (closed || transport.isDisposed) {
                                op.done?.resolve(Unit)
                                continue
                            }
                            if (op.bytes.isEmpty()) {
                                op.done?.resolve(Unit)
                                continue
                            }
                            try {
                                val needFlush = !transport.write(KNodeBuffer.wrap(op.bytes))
                                if (op.done != null) {
                                    if (needFlush) {
                                        transport.flush()
                                            .then { op.done.resolve(Unit) }
                                            .catchError { err -> op.done.reject(err) }
                                    } else {
                                        op.done.resolve(Unit)
                                    }
                                }
                            } catch (err: Throwable) {
                                if (op.done != null) {
                                    op.done.reject(err)
                                } else if (failOnError) {
                                    throw err
                                }
                            }
                        }
                        is WireOp.End -> {
                            val closed = stateLock.withLock { transportClosed || disposed }
                            if (closed || transport.isDisposed) {
                                op.done.resolve(Unit)
                                continue
                            }
                            try {
                                transport.end()
                                    .then { op.done.resolve(Unit) }
                                    .catchError { err ->
                                        val isClosed = stateLock.withLock { transportClosed || disposed }
                                        if (isClosed || transport.isDisposed) {
                                            op.done.resolve(Unit)
                                        } else {
                                            op.done.reject(err)
                                        }
                                    }
                            } catch (err: Throwable) {
                                val isClosed = stateLock.withLock { transportClosed || disposed }
                                if (isClosed || transport.isDisposed) {
                                    op.done.resolve(Unit)
                                } else {
                                    op.done.reject(err)
                                }
                            }
                        }
                    }
                }
            } catch (err: Throwable) {
                stateLock.withLock { drainingWire = false }
                throw err
            }
        }

        private fun onEncryptedBytes(bytes: ByteArray) {
            if (bytes.isEmpty() || !acquireOp()) return
            try {
                stateLock.withLock {
                    if (!disposed) writeToRbio(bytes)
                }
            } finally {
                releaseOp()
            }
            pump()
        }

        private fun onTransportEnd() {
            if (!acquireOp()) return
            try {
                stateLock.withLock {
                    transportEnded = true
                    PlatformTls.fnBioCtrl(rbio, PlatformTls.BIO_C_SET_BUF_MEM_EOF_RETURN, 0L, null)
                }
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
            val plainOut = mutableListOf<ByteArray>()
            var notifyHandshake = false
            var pushEof = false

            try {
                try {
                    stateLock.withLock {
                        if (!disposed) {
                            drainWbioIntoQueueLocked()
                            if (!handshakeComplete) {
                                PlatformTls.fnErrClearError?.invoke()
                                val rc = PlatformTls.fnSslDoHandshake(ssl)
                                drainWbioIntoQueueLocked()
                                if (rc == 1) {
                                    if (!isServer && rejectUnauthorized) {
                                        val vr = PlatformTls.fnSslGetVerifyResult(ssl)
                                        if (vr != 0L) {
                                            throw KNodeException("TLS verification failed: X509_VERIFY_$vr", code = "DEPTH_ZERO_SELF_SIGNED_CERT")
                                        }
                                    }
                                    handshakeComplete = true
                                    notifyHandshake = true
                                } else {
                                    val err = PlatformTls.fnSslGetError(ssl, rc)
                                    PlatformTls.fnErrClearError?.invoke()
                                    if (err != PlatformTls.SSL_ERROR_WANT_READ && err != PlatformTls.SSL_ERROR_WANT_WRITE) {
                                        val vr = PlatformTls.fnSslGetVerifyResult(ssl)
                                        throw KNodeException("OpenSSL handshake failed (err=$err, verify=$vr)", code = "ERR_TLS_HANDSHAKE")
                                    }
                                    if (transportEnded && PlatformTls.fnBioCtrl(rbio, PlatformTls.BIO_CTRL_PENDING, 0L, null) <= 0L) {
                                        throw KNodeException("TLS handshake EOF before completion", code = "ECONNRESET")
                                    }
                                }
                            }
                            if (handshakeComplete) {
                                val readBuf = ByteArray(32768)
                                while (true) {
                                    PlatformTls.fnErrClearError?.invoke()
                                    val n = readBuf.usePinned { pin ->
                                        PlatformTls.fnSslRead(ssl, pin.addressOf(0), readBuf.size)
                                    }
                                    drainWbioIntoQueueLocked()
                                    if (n > 0) {
                                        plainOut.add(readBuf.copyOf(n))
                                    } else {
                                        val err = PlatformTls.fnSslGetError(ssl, n)
                                        PlatformTls.fnErrClearError?.invoke()
                                        if (err == PlatformTls.SSL_ERROR_ZERO_RETURN) {
                                            if (!eofPushed) {
                                                eofPushed = true
                                                pushEof = true
                                            }
                                            break
                                        }
                                        if (err == PlatformTls.SSL_ERROR_WANT_READ || err == PlatformTls.SSL_ERROR_WANT_WRITE) {
                                            if (transportEnded && !eofPushed && PlatformTls.fnBioCtrl(rbio, PlatformTls.BIO_CTRL_PENDING, 0L, null) <= 0L) {
                                                eofPushed = true
                                                pushEof = true
                                            }
                                            break
                                        }
                                        if (err == PlatformTls.SSL_ERROR_SYSCALL && n == 0 && transportEnded) {
                                            if (!eofPushed) {
                                                eofPushed = true
                                                pushEof = true
                                            }
                                            break
                                        }
                                        throw KNodeException("SSL_read failed (err=$err)", code = "ERR_TLS_READ")
                                    }
                                }
                            }
                        }
                    }
                } finally {
                    releaseOp()
                }
                drainWireQueue(failOnError = true)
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

        override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> {
            val raw = chunk.toByteArray()
            if (raw.isEmpty()) return KNodePromise.resolve(Unit, eventLoop)
            if (!acquireOp()) {
                return KNodePromise.reject(KNodeException("TLS upgraded stream closed", code = "ERR_STREAM_DESTROYED"), eventLoop)
            }
            val resolvers = KNodePromise.withResolvers<Unit>(eventLoop)
            try {
                try {
                    stateLock.withLock {
                        if (disposed) {
                            throw KNodeException("TLS upgraded stream closed", code = "ERR_STREAM_DESTROYED")
                        }
                        var off = 0
                        raw.usePinned { pin ->
                            while (off < raw.size) {
                                PlatformTls.fnErrClearError?.invoke()
                                val n = PlatformTls.fnSslWrite(ssl, pin.addressOf(off), raw.size - off)
                                if (n <= 0) {
                                    val err = PlatformTls.fnSslGetError(ssl, n)
                                    PlatformTls.fnErrClearError?.invoke()
                                    drainWbioIntoQueueLocked()
                                    throw KNodeException("SSL_write failed (err=$err)", code = "ERR_TLS_WRITE")
                                }
                                off += n
                            }
                        }
                        drainWbioIntoQueueLocked(resolvers)
                    }
                } finally {
                    releaseOp()
                }
            } catch (err: Throwable) {
                drainWireQueue(failOnError = false)
                return KNodePromise.reject(err, eventLoop)
            }
            drainWireQueue(failOnError = false)
            return resolvers.promise
        }

        override fun finalWrite(): KNodePromise<Unit> {
            if (!acquireOp()) {
                return KNodePromise.resolve(Unit, eventLoop)
            }
            val resolvers = KNodePromise.withResolvers<Unit>(eventLoop)
            try {
                try {
                    stateLock.withLock {
                        if (disposed || transportClosed || transport.isDisposed) {
                            resolvers.resolve(Unit)
                            return@withLock
                        }
                        PlatformTls.fnErrClearError?.invoke()
                        PlatformTls.fnSslShutdown(ssl)
                        PlatformTls.fnErrClearError?.invoke()
                        drainWbioIntoQueueLocked()
                        pendingWireOps.addLast(WireOp.End(resolvers))
                    }
                } finally {
                    releaseOp()
                }
            } catch (err: Throwable) {
                drainWireQueue(failOnError = false)
                return KNodePromise.reject(err, eventLoop)
            }
            drainWireQueue(failOnError = false)
            return resolvers.promise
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
            val (toDispose, droppedOps, freeNow) = stateLock.withLock {
                if (disposed) {
                    Triple(null, emptyList<WireOp>(), false)
                } else {
                    disposed = true
                    val copy = disposables.toList()
                    disposables.clear()
                    val ops = pendingWireOps.toList()
                    pendingWireOps.clear()
                    val freeImmediate = activeOps == 0 && !freed
                    if (freeImmediate) freed = true
                    Triple(copy, ops, freeImmediate)
                }
            }
            if (toDispose == null) return
            for (op in droppedOps) {
                when (op) {
                    is WireOp.Data -> op.done?.reject(KNodeException("TLS upgraded stream closed", code = "ERR_STREAM_DESTROYED"))
                    is WireOp.End -> op.done.resolve(Unit)
                }
            }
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
