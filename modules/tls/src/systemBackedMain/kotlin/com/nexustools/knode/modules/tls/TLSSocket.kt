package com.nexustools.knode.modules.tls

import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.api.KNodeTlsSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsPeerCertificate
import com.nexustools.knode.modules.net.KNodeNet
import com.nexustools.knode.modules.stream.Duplex
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.runtime.knodeBlockingIoDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Node.js-compatible [KNodeTlsSocket] providing TLS-encrypted TCP streaming over platform native stacks.
 */
open class TLSSocket(
    allowHalfOpen: Boolean = false
) : Duplex(KNodeStreamOptions(autoDestroy = false), allowHalfOpen = allowHalfOpen), KNodeTlsSocket {
    private val socketLock = KNodePlatformLock()
    private val ioScope = CoroutineScope(SupervisorJob() + knodeBlockingIoDispatcher)
    private var ownerLoop: KNodeEventLoop = KNodeEventLoop.current()
    private var transport: TlsTransportConnection? = null
    private var connectingFlag = false
    private var destroyedFlag = false
    private var reffedFlag = true
    private var activeRefHeld = false
    private var readerStarted = false
    private var timeoutMsValue = 0L
    private var timeoutTimer: KNodeTimerHandle? = null
    private var pendingWrites = ArrayDeque<Pair<ByteArray, com.nexustools.knode.promise.KNodePromiseResolvers<Unit>>>()
    private var writingActive = false
    private var shutdownPending = false
    private var isServerSocket = false
    private var connectCancelHook: (() -> Unit)? = null

    internal constructor(
        accepted: TlsTransportConnection,
        allowHalfOpen: Boolean = false
    ) : this(allowHalfOpen = allowHalfOpen) {
        isServerSocket = true
        transport = accepted
        acquireLoopRef()
        startReadLoop()
    }

    override val encrypted: Boolean = true

    override val authorized: Boolean
        get() = socketLock.withLock { transport?.authorized ?: false }

    override val authorizationError: String?
        get() = socketLock.withLock { transport?.authorizationError }

    override val alpnProtocol: String?
        get() = socketLock.withLock { transport?.alpnProtocol }

    override val localAddress: String?
        get() = socketLock.withLock { transport?.localAddress }

    override val localPort: Int?
        get() = socketLock.withLock { transport?.localPort }

    override val remoteAddress: String?
        get() = socketLock.withLock { transport?.remoteAddress }

    override val remotePort: Int?
        get() = socketLock.withLock { transport?.remotePort }

    override val remoteFamily: String?
        get() = socketLock.withLock { transport?.remoteFamily }

    override val connecting: Boolean
        get() = socketLock.withLock { connectingFlag }

    override val destroyed: Boolean
        get() = socketLock.withLock { destroyedFlag }

    override fun getPeerCertificate(detailed: Boolean): KNodeTlsPeerCertificate? =
        socketLock.withLock { transport?.getPeerCertificate(detailed) }

    override fun getProtocol(): String? =
        socketLock.withLock { transport?.protocol }

    override fun getCipher(): String? =
        socketLock.withLock { transport?.cipherName }

    override fun onSecureConnect(listener: () -> Unit): KNodeDisposable =
        subscribe("secureConnect", KNodeEventListener { listener() })

    internal fun connectTls(options: KNodeTlsConnectOptions, secureConnectListener: (() -> Unit)?): TLSSocket {
        if (secureConnectListener != null) {
            onSecureConnect(secureConnectListener)
        }
        val loop = KNodeEventLoop.current()
        ownerLoop = loop
        val skipConnect = socketLock.withLock {
            if (destroyedFlag) true else {
                connectingFlag = true
                false
            }
        }
        if (skipConnect) return this
        if (options.timeoutMs > 0L) {
            setTimeout(options.timeoutMs)
        }
        acquireLoopRef()
        ioScope.launch {
            try {
                val conn = PlatformTls.connectTls(options) { cancelFn ->
                    val cancelNow = socketLock.withLock {
                        if (destroyedFlag) {
                            true
                        } else {
                            connectCancelHook = cancelFn
                            false
                        }
                    }
                    if (cancelNow) {
                        cancelFn()
                    }
                }
                socketLock.withLock { connectCancelHook = null }
                onTlsConnected(loop, conn)
            } catch (err: Throwable) {
                socketLock.withLock { connectCancelHook = null }
                loop.enqueuePendingCallback { destroy(err) }
            }
        }
        return this
    }

    override fun connect(options: KNodeNetConnectOptions, connectionListener: (() -> Unit)?): KNodeNetSocket =
        connectTls(KNodeTlsConnectOptions(port = options.port, host = options.host, timeoutMs = options.timeoutMs), connectionListener)

    override fun address(): KNodeSocketAddress? {
        val addr = localAddress ?: return null
        val port = localPort ?: 0
        val fam = if (KNodeNet.isIPv6(addr)) "IPv6" else "IPv4"
        return KNodeSocketAddress(address = addr, family = fam, port = port)
    }

    override fun setTimeout(timeoutMs: Long, callback: (() -> Unit)?): KNodeNetSocket {
        if (callback != null) onTimeout(callback)
        socketLock.withLock { timeoutMsValue = timeoutMs.coerceAtLeast(0L) }
        resetInactivityTimer()
        return this
    }

    override fun setNoDelay(noDelay: Boolean): KNodeNetSocket {
        socketLock.withLock { transport }?.setNoDelay(noDelay)
        return this
    }

    override fun setKeepAlive(enable: Boolean, initialDelayMs: Long): KNodeNetSocket {
        socketLock.withLock { transport }?.setKeepAlive(enable, initialDelayMs)
        return this
    }

    override fun ref(): KNodeNetSocket {
        socketLock.withLock {
            reffedFlag = true
            if (!destroyedFlag && !activeRefHeld) {
                activeRefHeld = true
                ownerLoop.addRef()
            }
        }
        return this
    }

    override fun unref(): KNodeNetSocket {
        socketLock.withLock {
            reffedFlag = false
            if (activeRefHeld) {
                activeRefHeld = false
                ownerLoop.removeRef()
            }
        }
        return this
    }

    override fun destroy(error: Throwable?): KNodeNetSocket {
        val (alreadyDestroyed, cancelHook) = socketLock.withLock {
            if (destroyedFlag) {
                true to null
            } else {
                destroyedFlag = true
                connectingFlag = false
                val hook = connectCancelHook
                connectCancelHook = null
                false to hook
            }
        }
        if (alreadyDestroyed) return this
        cancelTimer()
        cancelHook?.invoke()
        val conn = socketLock.withLock {
            val c = transport
            transport = null
            c
        }
        conn?.close()
        val queued = socketLock.withLock {
            val copy = pendingWrites.toList()
            pendingWrites.clear()
            copy
        }
        val abortErr = error ?: KNodeException("TLS socket destroyed", code = "ERR_SOCKET_DESTROYED")
        for ((_, res) in queued) res.reject(abortErr)
        ioScope.cancel()
        if (error != null) emit("error", error)
        super.dispose()
        releaseLoopRef()
        return this
    }

    override fun onConnect(listener: () -> Unit): KNodeDisposable =
        subscribe("connect", KNodeEventListener { listener() })

    override fun onTimeout(listener: () -> Unit): KNodeDisposable =
        subscribe("timeout", KNodeEventListener { listener() })

    override fun onLookup(
        listener: (err: Throwable?, address: String?, family: Int?, host: String?) -> Unit
    ): KNodeDisposable = subscribe("lookup", KNodeEventListener { args ->
        listener(args.getOrNull(0) as? Throwable, args.getOrNull(1) as? String, args.getOrNull(2) as? Int, args.getOrNull(3) as? String)
    })

    override fun closeSocket(): KNodePromise<Unit> {
        destroy()
        return KNodePromise.resolve(Unit, KNodeEventLoop.current())
    }

    override fun close(): KNodePromise<Unit> = closeSocket()

    override fun write(buffer: KNodeBuffer): Boolean {
        if (socketLock.withLock { destroyedFlag }) {
            throw KNodeException("Cannot write after stream destroyed", code = "ERR_STREAM_DESTROYED")
        }
        return super<Duplex>.write(buffer)
    }

    override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> {
        val loop = KNodeEventLoop.current()
        val resolvers = KNodePromise.withResolvers<Unit>(loop)
        val raw = chunk.toByteArray()
        val (wasDestroyed, shouldFlush) = socketLock.withLock {
            if (destroyedFlag) true to false else {
                pendingWrites.addLast(raw to resolvers)
                val flush = transport != null && !writingActive
                if (flush) writingActive = true
                false to flush
            }
        }
        if (wasDestroyed) return KNodePromise.reject(KNodeException("TLS socket closed", code = "ERR_SOCKET_CLOSED"), loop)
        if (shouldFlush) flushPendingWrites(loop)
        return resolvers.promise
    }

    override fun finalWrite(): KNodePromise<Unit> {
        val loop = ownerLoop
        val conn = socketLock.withLock {
            if (destroyedFlag) null else {
                shutdownPending = true
                if (pendingWrites.isEmpty() && !writingActive) transport else null
            }
        }
        if (conn == null) {
            return KNodePromise.resolve(Unit, loop)
        }
        val resolvers = KNodePromise.withResolvers<Unit>(loop)
        ioScope.launch {
            try {
                val halfClosed = conn.shutdownWrite()
                loop.enqueuePendingCallback {
                    resolvers.resolve(Unit)
                    val shouldDestroy = !socketLock.withLock { destroyedFlag } &&
                        ((!allowHalfOpen && (isEnded || (isServerSocket && !halfClosed))) || (isEnded && !halfClosed))
                    if (shouldDestroy) {
                        // Defer destroy() until after WritableState's finalizer microtask sets
                        // finishedFlag = true and resolves end() waiters.
                        loop.enqueuePendingCallback { destroy() }
                    }
                }
            } catch (err: Throwable) {
                if (socketLock.withLock { destroyedFlag }) {
                    loop.enqueuePendingCallback { resolvers.resolve(Unit) }
                } else {
                    loop.enqueuePendingCallback {
                        resolvers.reject(err)
                        destroy(err)
                    }
                }
            }
        }
        return resolvers.promise
    }

    override fun constructRead(size: Int) {
        if (socketLock.withLock { transport != null && !readerStarted }) {
            startReadLoop()
        }
    }

    private fun onTlsConnected(loop: KNodeEventLoop, conn: TlsTransportConnection) {
        if (socketLock.withLock { destroyedFlag }) {
            conn.close()
            return
        }
        socketLock.withLock {
            transport = conn
            connectingFlag = false
        }
        loop.enqueuePendingCallback {
            resetInactivityTimer()
            emit("connect")
            emit("secureConnect")
            startReadLoop()
            val shouldFlush = socketLock.withLock {
                if (!destroyedFlag && transport != null && !writingActive && pendingWrites.isNotEmpty()) {
                    writingActive = true
                    true
                } else {
                    false
                }
            }
            if (shouldFlush) {
                flushPendingWrites(loop)
            }
        }
    }

    private fun startReadLoop() {
        val conn = socketLock.withLock {
            if (readerStarted || destroyedFlag || transport == null) null else {
                readerStarted = true
                transport
            }
        } ?: return
        val loop = ownerLoop
        ioScope.launch {
            while (!socketLock.withLock { destroyedFlag }) {
                val bytes = try {
                    conn.readChunk(65536)
                } catch (err: Throwable) {
                    if (!socketLock.withLock { destroyedFlag }) {
                        loop.enqueuePendingCallback { destroy(err) }
                    }
                    return@launch
                }
                if (bytes == null) {
                    loop.enqueuePendingCallback {
                        push(null)
                        val idle = socketLock.withLock { pendingWrites.isEmpty() && !writingActive }
                        val endInFlight = !isWritable && !isFinished && !isDisposed
                        if (!allowHalfOpen && idle && !endInFlight) destroy()
                    }
                    return@launch
                }
                if (bytes.isNotEmpty()) {
                    loop.enqueuePendingCallback {
                        resetInactivityTimer()
                        push(KNodeBuffer.wrap(bytes))
                    }
                }
            }
        }
    }

    private fun flushPendingWrites(loop: KNodeEventLoop) {
        ioScope.launch {
            while (true) {
                val item = socketLock.withLock {
                    if (destroyedFlag || transport == null || pendingWrites.isEmpty()) {
                        writingActive = false
                        null
                    } else {
                        pendingWrites.removeFirst() to transport!!
                    }
                } ?: break
                val (pair, conn) = item
                val (bytes, resolver) = pair
                try {
                    if (bytes.isNotEmpty()) conn.writeBytes(bytes)
                    loop.enqueuePendingCallback {
                        resetInactivityTimer()
                        resolver.resolve(Unit)
                    }
                } catch (err: Throwable) {
                    loop.enqueuePendingCallback {
                        resolver.reject(err)
                        destroy(err)
                    }
                    return@launch
                }
            }
            val shouldShutdown = socketLock.withLock { shutdownPending && !destroyedFlag }
            val conn = socketLock.withLock { transport }
            if (shouldShutdown && conn != null) {
                try {
                    val halfClosed = conn.shutdownWrite()
                    val shouldDestroy = (!allowHalfOpen && (isEnded || (isServerSocket && !halfClosed))) || (isEnded && !halfClosed)
                    if (shouldDestroy) {
                        loop.enqueuePendingCallback { destroy() }
                    }
                } catch (err: Throwable) {
                    loop.enqueuePendingCallback { destroy(err) }
                }
            } else if (!allowHalfOpen && isEnded && !socketLock.withLock { destroyedFlag }) {
                loop.enqueuePendingCallback {
                    val idle = socketLock.withLock { pendingWrites.isEmpty() && !writingActive && !destroyedFlag }
                    val endInFlight = !isWritable && !isFinished && !isDisposed
                    if (idle && !endInFlight) destroy()
                }
            }
        }
    }

    private fun resetInactivityTimer() {
        cancelTimer()
        val ms = socketLock.withLock { timeoutMsValue }
        if (ms <= 0L || socketLock.withLock { destroyedFlag }) return
        val timer = ownerLoop.setTimeout(ms) { emit("timeout") }
        timer.unref()
        socketLock.withLock { timeoutTimer = timer }
    }

    private fun cancelTimer() {
        val t = socketLock.withLock {
            val cur = timeoutTimer
            timeoutTimer = null
            cur
        }
        t?.cancel()
    }

    private fun acquireLoopRef() {
        socketLock.withLock {
            if (reffedFlag && !activeRefHeld) {
                activeRefHeld = true
                ownerLoop.addRef()
            }
        }
    }

    private fun releaseLoopRef() {
        socketLock.withLock {
            if (activeRefHeld) {
                activeRefHeld = false
                ownerLoop.removeRef()
            }
        }
    }
}
