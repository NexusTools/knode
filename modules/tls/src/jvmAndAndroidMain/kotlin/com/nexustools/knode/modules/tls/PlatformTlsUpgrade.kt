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
import com.nexustools.knode.runtime.knodeBlockingIoDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLEngineResult
import javax.net.ssl.SSLException

internal actual object PlatformTlsUpgrade {
    actual fun upgradeClient(
        socket: KNodeDuplex,
        initialBufferedBytes: ByteArray,
        tlsOptions: KNodeTlsConnectOptions,
        eventLoop: KNodeEventLoop
    ): KNodePromise<KNodeDuplex> {
        val tlsOpts = KNodeTlsOptions(
            key = tlsOptions.key,
            cert = tlsOptions.cert,
            ca = tlsOptions.ca,
            alpnProtocols = tlsOptions.alpnProtocols,
            minVersion = tlsOptions.minVersion,
            maxVersion = tlsOptions.maxVersion,
            rejectUnauthorized = tlsOptions.rejectUnauthorized
        )
        val serverAuthErrors = ConcurrentHashMap<Any, String>()
        val engine = try {
            val ctx = PlatformTls.buildSslContext(
                options = tlsOpts,
                isServer = false,
                clientAuthErrors = null,
                serverAuthErrors = serverAuthErrors
            )
            val peerHost = tlsOptions.servername?.takeIf { it.isNotEmpty() } ?: tlsOptions.host
            val eng = if (peerHost.isNotEmpty()) {
                ctx.createSSLEngine(peerHost, tlsOptions.port)
            } else {
                ctx.createSSLEngine()
            }
            eng.useClientMode = true
            val params = eng.sslParameters
            val sni = tlsOptions.servername
            if (!sni.isNullOrEmpty() && !PlatformTls.isNumericIp(sni)) {
                params.serverNames = listOf(SNIHostName(sni))
            }
            if (tlsOptions.rejectUnauthorized) {
                params.endpointIdentificationAlgorithm = "HTTPS"
            }
            PlatformTls.applyVersionBounds(params, tlsOptions.minVersion, tlsOptions.maxVersion)
            JvmTlsAlpnSupport.applyAlpnProtocols(params, tlsOptions.alpnProtocols)
            eng.sslParameters = params
            eng
        } catch (err: Throwable) {
            return KNodePromise.reject(err, eventLoop)
        }
        return EngineTlsDuplex(
            transport = socket,
            engine = engine,
            initialBufferedBytes = initialBufferedBytes,
            eventLoop = eventLoop,
            authErrorsToClean = serverAuthErrors
        ).startHandshake()
    }

    actual fun upgradeServer(
        socket: KNodeDuplex,
        initialBufferedBytes: ByteArray,
        tlsOptions: KNodeTlsOptions,
        eventLoop: KNodeEventLoop
    ): KNodePromise<KNodeDuplex> {
        val clientAuthErrors = ConcurrentHashMap<Any, String>()
        val engine = try {
            val ctx = PlatformTls.buildSslContext(
                options = tlsOptions,
                isServer = true,
                clientAuthErrors = clientAuthErrors,
                serverAuthErrors = null
            )
            val eng = ctx.createSSLEngine()
            eng.useClientMode = false
            if (tlsOptions.requestCert) {
                if (tlsOptions.rejectUnauthorized) {
                    eng.needClientAuth = true
                } else {
                    eng.wantClientAuth = true
                }
            }
            val params = eng.sslParameters
            PlatformTls.applyVersionBounds(params, tlsOptions.minVersion, tlsOptions.maxVersion)
            JvmTlsAlpnSupport.applyAlpnProtocols(params, tlsOptions.alpnProtocols)
            eng.sslParameters = params
            eng
        } catch (err: Throwable) {
            return KNodePromise.reject(err, eventLoop)
        }
        return EngineTlsDuplex(
            transport = socket,
            engine = engine,
            initialBufferedBytes = initialBufferedBytes,
            eventLoop = eventLoop,
            authErrorsToClean = clientAuthErrors
        ).startHandshake()
    }

    private class EngineTlsDuplex(
        private val transport: KNodeDuplex,
        private val engine: SSLEngine,
        initialBufferedBytes: ByteArray,
        private val eventLoop: KNodeEventLoop,
        private val authErrorsToClean: ConcurrentHashMap<Any, String>
    ) : Duplex(KNodeStreamOptions(autoDestroy = false), allowHalfOpen = transport.allowHalfOpen) {
        private val lock = KNodePlatformLock()
        private val taskScope = CoroutineScope(SupervisorJob() + knodeBlockingIoDispatcher)
        private val handshakeResolvers = KNodePromise.withResolvers<KNodeDuplex>(eventLoop)

        private var inNetBuf: ByteBuffer = ByteBuffer.allocate(
            maxOf(engine.session.packetBufferSize, initialBufferedBytes.size, 32768)
        ).apply {
            if (initialBufferedBytes.isNotEmpty()) {
                put(initialBufferedBytes)
            }
            flip()
        }
        private var inAppBuf: ByteBuffer = ByteBuffer.allocate(engine.session.applicationBufferSize.coerceAtLeast(32768))
        private var outNetBuf: ByteBuffer = ByteBuffer.allocate(engine.session.packetBufferSize.coerceAtLeast(32768))

        private var handshakeComplete = false
        private var taskRunning = false
        private var transportEnded = false
        private var transportClosed = false
        private var eofPushed = false
        private var disposed = false
        private var pendingDisposeOnFinalize = false
        private val preHandshakePlaintext = ArrayDeque<ByteArray>()
        private val disposables = mutableListOf<KNodeDisposable>()

        fun startHandshake(): KNodePromise<KNodeDuplex> {
            disposables.add(transport.onData { buf -> onEncryptedData(buf.toByteArray()) })
            disposables.add(transport.onEnd { onTransportEnd() })
            disposables.add(transport.onError { err -> failStream(err) })
            disposables.add(transport.onClose { onTransportClose() })
            disposables.add(onFinish {
                val shouldDispose = lock.withLock {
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
            try {
                engine.beginHandshake()
            } catch (err: Throwable) {
                failStream(err)
                return handshakeResolvers.promise
            }
            transport.resume()
            pumpEngine()
            return handshakeResolvers.promise
        }

        private fun onEncryptedData(bytes: ByteArray) {
            if (bytes.isEmpty()) return
            val shouldPump = lock.withLock {
                if (disposed) {
                    false
                } else {
                    appendInNet(bytes)
                    true
                }
            }
            if (shouldPump) {
                pumpEngine()
            }
        }

        private fun onTransportEnd() {
            lock.withLock { transportEnded = true }
            pumpEngine()
        }

        private fun onTransportClose() {
            val pendingHandshake = lock.withLock {
                transportClosed = true
                !handshakeComplete && !disposed
            }
            if (pendingHandshake) {
                failStream(KNodeException("Underlying socket closed during TLS upgrade", code = "ECONNRESET"))
                return
            }
            val (pushEofNow, disposeNow) = lock.withLock {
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

        private fun appendInNet(bytes: ByteArray) {
            inNetBuf.compact()
            if (inNetBuf.remaining() < bytes.size) {
                val needed = inNetBuf.position() + bytes.size
                val grown = ByteBuffer.allocate(maxOf(inNetBuf.capacity() * 2, needed))
                inNetBuf.flip()
                grown.put(inNetBuf)
                inNetBuf = grown
                inNetBuf.limit(inNetBuf.capacity())
                inNetBuf.position(grown.position())
            }
            inNetBuf.put(bytes)
            inNetBuf.flip()
        }

        private fun pumpEngine() {
            var notifyHandshake = false
            var pushEof = false
            val plainOut = mutableListOf<ByteArray>()
            val netOut = mutableListOf<ByteArray>()
            var delegatedTask: Runnable? = null

            var shouldPump = true
            try {
                lock.withLock {
                    if (disposed || taskRunning) {
                        shouldPump = false
                        return@withLock
                    }
                    var progress = true
                    while (progress && !disposed && !taskRunning) {
                        progress = false
                        when (engine.handshakeStatus) {
                            SSLEngineResult.HandshakeStatus.NEED_WRAP -> {
                                outNetBuf.clear()
                                val res = engine.wrap(EMPTY_BUFFER, outNetBuf)
                                if (outNetBuf.position() > 0) {
                                    outNetBuf.flip()
                                    val chunk = ByteArray(outNetBuf.remaining())
                                    outNetBuf.get(chunk)
                                    netOut.add(chunk)
                                    progress = true
                                }
                                when (res.status) {
                                    SSLEngineResult.Status.BUFFER_OVERFLOW -> {
                                        outNetBuf = ByteBuffer.allocate(
                                            maxOf(outNetBuf.capacity() * 2, engine.session.packetBufferSize)
                                        )
                                        progress = true
                                    }
                                    SSLEngineResult.Status.CLOSED -> {
                                        if (!handshakeComplete) {
                                            throw KNodeException("TLS handshake closed during wrap", code = "ERR_TLS_HANDSHAKE")
                                        }
                                    }
                                    SSLEngineResult.Status.OK -> {
                                        if (res.handshakeStatus == SSLEngineResult.HandshakeStatus.FINISHED ||
                                            res.handshakeStatus == SSLEngineResult.HandshakeStatus.NOT_HANDSHAKING
                                        ) {
                                            if (!handshakeComplete) {
                                                handshakeComplete = true
                                                notifyHandshake = true
                                            }
                                            progress = true
                                        }
                                    }
                                    SSLEngineResult.Status.BUFFER_UNDERFLOW -> Unit
                                }
                            }
                            SSLEngineResult.HandshakeStatus.NEED_TASK -> {
                                val nextTask = engine.delegatedTask
                                if (nextTask != null) {
                                    taskRunning = true
                                    delegatedTask = nextTask
                                }
                            }
                            else -> {
                                val hsStatus = engine.handshakeStatus
                                if (hsStatus == SSLEngineResult.HandshakeStatus.FINISHED && !handshakeComplete) {
                                    handshakeComplete = true
                                    notifyHandshake = true
                                    progress = true
                                }
                                val needUnwrapAgain = hsStatus != SSLEngineResult.HandshakeStatus.NEED_UNWRAP &&
                                    hsStatus != SSLEngineResult.HandshakeStatus.NOT_HANDSHAKING &&
                                    hsStatus != SSLEngineResult.HandshakeStatus.FINISHED
                                if (hsStatus == SSLEngineResult.HandshakeStatus.NEED_UNWRAP && !inNetBuf.hasRemaining()) {
                                    if (transportEnded && !handshakeComplete) {
                                        throw KNodeException("TLS handshake EOF before completion", code = "ECONNRESET")
                                    }
                                } else if (inNetBuf.hasRemaining() || needUnwrapAgain) {
                                    inAppBuf.clear()
                                    val res = engine.unwrap(inNetBuf, inAppBuf)
                                    if (inAppBuf.position() > 0) {
                                        inAppBuf.flip()
                                        val chunk = ByteArray(inAppBuf.remaining())
                                        inAppBuf.get(chunk)
                                        if (handshakeComplete || res.handshakeStatus == SSLEngineResult.HandshakeStatus.FINISHED) {
                                            plainOut.add(chunk)
                                        } else {
                                            preHandshakePlaintext.addLast(chunk)
                                        }
                                    }
                                    when (res.status) {
                                        SSLEngineResult.Status.OK -> {
                                            if (res.handshakeStatus == SSLEngineResult.HandshakeStatus.FINISHED && !handshakeComplete) {
                                                handshakeComplete = true
                                                notifyHandshake = true
                                            }
                                            if (inNetBuf.hasRemaining() || res.handshakeStatus != SSLEngineResult.HandshakeStatus.NEED_UNWRAP) {
                                                progress = true
                                            }
                                        }
                                        SSLEngineResult.Status.BUFFER_OVERFLOW -> {
                                            inAppBuf = ByteBuffer.allocate(
                                                maxOf(inAppBuf.capacity() * 2, engine.session.applicationBufferSize)
                                            )
                                            progress = true
                                        }
                                        SSLEngineResult.Status.BUFFER_UNDERFLOW -> {
                                            if (transportEnded) {
                                                if (!handshakeComplete) {
                                                    throw KNodeException("TLS handshake EOF before completion", code = "ECONNRESET")
                                                } else if (!eofPushed) {
                                                    eofPushed = true
                                                    pushEof = true
                                                }
                                            }
                                        }
                                        SSLEngineResult.Status.CLOSED -> {
                                            if (!handshakeComplete) {
                                                throw KNodeException("TLS peer closed during handshake", code = "ECONNRESET")
                                            } else if (!eofPushed) {
                                                eofPushed = true
                                                pushEof = true
                                            }
                                        }
                                    }
                                } else if (transportEnded && !eofPushed) {
                                    eofPushed = true
                                    pushEof = true
                                }
                            }
                        }
                    }
                    if (notifyHandshake && preHandshakePlaintext.isNotEmpty()) {
                        while (preHandshakePlaintext.isNotEmpty()) {
                            plainOut.add(0, preHandshakePlaintext.removeLast())
                        }
                    }
                }
            } catch (err: SSLException) {
                failStream(KNodeException(err.message ?: "TLS upgrade error", code = "ERR_TLS_HANDSHAKE", cause = err))
                return
            } catch (err: Throwable) {
                failStream(err)
                return
            }
            if (!shouldPump) return

            for (bytes in netOut) {
                if (bytes.isNotEmpty()) {
                    try {
                        transport.write(KNodeBuffer.wrap(bytes))
                    } catch (err: Throwable) {
                        failStream(err)
                        return
                    }
                }
            }

            if (notifyHandshake) {
                authErrorsToClean.remove(engine)
                handshakeResolvers.resolve(this)
            }
            for (chunk in plainOut) {
                push(KNodeBuffer.from(chunk))
            }
            if (pushEof) {
                push(null)
            }

            val task = delegatedTask
            if (task != null) {
                taskScope.launch {
                    try {
                        task.run()
                        var more = lock.withLock { engine.delegatedTask }
                        while (more != null) {
                            more.run()
                            more = lock.withLock { engine.delegatedTask }
                        }
                        lock.withLock { taskRunning = false }
                        eventLoop.dispatchCallback { pumpEngine() }
                    } catch (err: Throwable) {
                        lock.withLock { taskRunning = false }
                        eventLoop.dispatchCallback { failStream(err) }
                    }
                    eventLoop.hook.wakeUp()
                }
            }
        }

        override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> {
            val raw = chunk.toByteArray()
            if (raw.isEmpty()) return KNodePromise.resolve(Unit, eventLoop)
            val packets = mutableListOf<ByteArray>()
            try {
                lock.withLock {
                    if (disposed) {
                        throw KNodeException("TLS upgraded stream closed", code = "ERR_STREAM_DESTROYED")
                    }
                    val src = ByteBuffer.wrap(raw)
                    while (src.hasRemaining()) {
                        outNetBuf.clear()
                        val res = engine.wrap(src, outNetBuf)
                        if (outNetBuf.position() > 0) {
                            outNetBuf.flip()
                            val out = ByteArray(outNetBuf.remaining())
                            outNetBuf.get(out)
                            packets.add(out)
                        }
                        when (res.status) {
                            SSLEngineResult.Status.OK -> Unit
                            SSLEngineResult.Status.BUFFER_OVERFLOW -> {
                                outNetBuf = ByteBuffer.allocate(
                                    maxOf(outNetBuf.capacity() * 2, engine.session.packetBufferSize)
                                )
                            }
                            SSLEngineResult.Status.CLOSED -> {
                                throw KNodeException("TLS outbound stream closed", code = "ERR_STREAM_WRITE_AFTER_END")
                            }
                            SSLEngineResult.Status.BUFFER_UNDERFLOW -> break
                        }
                    }
                }
            } catch (err: Throwable) {
                return KNodePromise.reject(err, eventLoop)
            }
            return writePacketsToTransport(packets)
        }

        private fun writePacketsToTransport(packets: List<ByteArray>): KNodePromise<Unit> {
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
            val closePackets = mutableListOf<ByteArray>()
            try {
                lock.withLock {
                    if (!disposed) {
                        engine.closeOutbound()
                        var guard = 0
                        while (!engine.isOutboundDone && guard < 16) {
                            guard++
                            outNetBuf.clear()
                            val res = engine.wrap(EMPTY_BUFFER, outNetBuf)
                            if (outNetBuf.position() > 0) {
                                outNetBuf.flip()
                                val out = ByteArray(outNetBuf.remaining())
                                outNetBuf.get(out)
                                closePackets.add(out)
                            }
                            if (res.status == SSLEngineResult.Status.BUFFER_OVERFLOW) {
                                outNetBuf = ByteBuffer.allocate(
                                    maxOf(outNetBuf.capacity() * 2, engine.session.packetBufferSize)
                                )
                            } else if (res.status == SSLEngineResult.Status.CLOSED || outNetBuf.position() == 0) {
                                break
                            }
                        }
                    }
                }
            } catch (err: Throwable) {
                return KNodePromise.reject(err, eventLoop)
            }
            if (lock.withLock { transportClosed } || transport.isDisposed) {
                return KNodePromise.resolve(Unit, eventLoop)
            }
            return writePacketsToTransport(closePackets).thenCompose {
                if (lock.withLock { transportClosed } || transport.isDisposed) {
                    KNodePromise.resolve(Unit, eventLoop)
                } else {
                    transport.end()
                }
            }.catchCompose { err ->
                if (lock.withLock { transportClosed } || transport.isDisposed) {
                    KNodePromise.resolve(Unit, eventLoop)
                } else {
                    KNodePromise.reject(err, eventLoop)
                }
            }
        }

        private fun failStream(err: Throwable) {
            val shouldFailAndHandshake = lock.withLock {
                if (disposed) {
                    null
                } else {
                    !handshakeComplete
                }
            } ?: return
            disposeResources()
            if (shouldFailAndHandshake) {
                handshakeResolvers.reject(err)
                if (listenerCount("error") > 0) {
                    destroyStream(err)
                } else {
                    super.dispose()
                }
            } else {
                destroyStream(err)
            }
        }

        private fun disposeResources() {
            val toDispose = lock.withLock {
                if (disposed) {
                    null
                } else {
                    disposed = true
                    val copy = disposables.toList()
                    disposables.clear()
                    copy
                }
            } ?: return
            authErrorsToClean.remove(engine)
            for (d in toDispose) d.dispose()
            if (!engine.isOutboundDone) {
                engine.closeOutbound()
            }
            taskScope.cancel()
        }

        override fun dispose() {
            disposeResources()
            super.dispose()
            transport.close()
        }

        private companion object {
            private val EMPTY_BUFFER: ByteBuffer = ByteBuffer.allocate(0)
        }
    }
}
