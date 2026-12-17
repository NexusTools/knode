package com.nexustools.knode.modules.net

import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.model.KNodeDnsLookupOptions
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.modules.dns.KNodeDns
import com.nexustools.knode.modules.stream.Duplex
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.runtime.knodeBlockingIoDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Node.js-compatible [KNodeNetSocket] TCP and IPC duplex stream implementation.
 */
open class Socket(
    allowHalfOpen: Boolean = false
) : Duplex(KNodeStreamOptions(autoDestroy = false), allowHalfOpen = allowHalfOpen), KNodeNetSocket {
    private val socketLock = KNodePlatformLock()
    private val ioScope = CoroutineScope(SupervisorJob() + knodeBlockingIoDispatcher)
    private var ownerLoop: KNodeEventLoop = KNodeEventLoop.current()
    private var transport: NetTransportConnection? = null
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
    private var shutdownWaiter: com.nexustools.knode.promise.KNodePromiseResolvers<Unit>? = null

    private var cachedLocalAddr: String? = null
    private var cachedLocalPort: Int? = null
    private var cachedRemoteAddr: String? = null
    private var cachedRemotePort: Int? = null
    private var cachedRemoteFamily: String? = null

    internal constructor(
        accepted: NetTransportConnection,
        allowHalfOpen: Boolean,
        noDelay: Boolean,
        keepAlive: Boolean,
        keepAliveInitialDelayMs: Long,
        pauseOnConnect: Boolean
    ) : this(allowHalfOpen = allowHalfOpen) {
        transport = accepted
        cachedLocalAddr = accepted.localAddress
        cachedLocalPort = accepted.localPort
        cachedRemoteAddr = accepted.remoteAddress
        cachedRemotePort = accepted.remotePort
        cachedRemoteFamily = accepted.remoteFamily
        if (noDelay) accepted.setNoDelay(true)
        if (keepAlive) accepted.setKeepAlive(true, keepAliveInitialDelayMs)
        acquireLoopRef()
        if (!pauseOnConnect) {
            startReadLoop()
        }
    }

    override val localAddress: String?
        get() = socketLock.withLock { transport?.localAddress ?: cachedLocalAddr }

    override val localPort: Int?
        get() = socketLock.withLock { transport?.localPort ?: cachedLocalPort }

    override val remoteAddress: String?
        get() = socketLock.withLock { transport?.remoteAddress ?: cachedRemoteAddr }

    override val remotePort: Int?
        get() = socketLock.withLock { transport?.remotePort ?: cachedRemotePort }

    override val remoteFamily: String?
        get() = socketLock.withLock { transport?.remoteFamily ?: cachedRemoteFamily }

    override val connecting: Boolean
        get() = socketLock.withLock { connectingFlag }

    override val destroyed: Boolean
        get() = socketLock.withLock { destroyedFlag }

    override fun connect(options: KNodeNetConnectOptions, connectionListener: (() -> Unit)?): KNodeNetSocket {
        if (connectionListener != null) {
            onConnect(connectionListener)
        }
        val loop = KNodeEventLoop.current()
        ownerLoop = loop
        val skipConnect = socketLock.withLock {
            if (destroyedFlag) {
                true
            } else {
                connectingFlag = true
                false
            }
        }
        if (skipConnect) return this

        if (options.timeoutMs > 0L) {
            setTimeout(options.timeoutMs)
        }
        acquireLoopRef()

        val pathTarget = options.path
        if (pathTarget != null) {
            ioScope.launch {
                try {
                    val conn = PlatformNet.connectIpc(pathTarget)
                    onConnected(loop, conn, options)
                } catch (err: Throwable) {
                    onConnectFailed(loop, err)
                }
            }
            return this
        }

        val host = options.host.ifEmpty { "127.0.0.1" }
        if (IpAddressValidator.isIP(host) != 0) {
            ioScope.launch {
                try {
                    val conn = PlatformNet.connectTcp(host, options.port, options)
                    onConnected(loop, conn, options)
                } catch (err: Throwable) {
                    onConnectFailed(loop, err)
                }
            }
            return this
        }

        KNodeDns.lookup(host, KNodeDnsLookupOptions(family = options.family)).then { addrs ->
            val first = addrs.first()
            loop.enqueuePendingCallback {
                emit("lookup", null, first.address, first.family, host)
            }
            ioScope.launch {
                try {
                    val conn = PlatformNet.connectTcp(first.address, options.port, options)
                    onConnected(loop, conn, options)
                } catch (err: Throwable) {
                    onConnectFailed(loop, err)
                }
            }
            Unit
        }.catchError { lookupErr ->
            loop.enqueuePendingCallback {
                emit("lookup", lookupErr, null, null, host)
            }
            onConnectFailed(loop, lookupErr)
        }
        return this
    }

    private fun onConnected(
        loop: KNodeEventLoop,
        conn: NetTransportConnection,
        options: KNodeNetConnectOptions
    ) {
        if (socketLock.withLock { destroyedFlag }) {
            conn.close()
            return
        }
        socketLock.withLock {
            transport = conn
            connectingFlag = false
            cachedLocalAddr = conn.localAddress
            cachedLocalPort = conn.localPort
            cachedRemoteAddr = conn.remoteAddress
            cachedRemotePort = conn.remotePort
            cachedRemoteFamily = conn.remoteFamily
        }
        if (options.noDelay) conn.setNoDelay(true)
        if (options.keepAlive) conn.setKeepAlive(true, options.keepAliveInitialDelayMs)

        loop.enqueuePendingCallback {
            resetInactivityTimer()
            emit("connect")
            startReadLoop()
            var shutWaiter: com.nexustools.knode.promise.KNodePromiseResolvers<Unit>? = null
            val (shouldFlush, shutNow) = socketLock.withLock {
                if (destroyedFlag || transport == null) {
                    false to false
                } else if (!writingActive && pendingWrites.isNotEmpty()) {
                    writingActive = true
                    true to false
                } else if (shutdownPending && !writingActive && pendingWrites.isEmpty()) {
                    shutWaiter = shutdownWaiter
                    shutdownWaiter = null
                    false to true
                } else {
                    false to false
                }
            }
            if (shouldFlush) {
                flushPendingWrites(loop)
            } else if (shutNow) {
                launchShutdownWrite(loop, conn, shutWaiter)
            }
        }
    }

    private fun onConnectFailed(loop: KNodeEventLoop, err: Throwable) {
        loop.enqueuePendingCallback {
            destroy(err)
        }
    }

    override fun address(): KNodeSocketAddress? {
        val addr = localAddress ?: return null
        val port = localPort ?: 0
        val fam = if (IpAddressValidator.isIPv6(addr)) "IPv6" else "IPv4"
        return KNodeSocketAddress(address = addr, family = fam, port = port)
    }

    override fun setTimeout(timeoutMs: Long, callback: (() -> Unit)?): KNodeNetSocket {
        if (callback != null) onTimeout(callback)
        socketLock.withLock {
            timeoutMsValue = timeoutMs.coerceAtLeast(0L)
        }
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
        val alreadyDestroyed = socketLock.withLock {
            if (destroyedFlag) true else {
                destroyedFlag = true
                connectingFlag = false
                false
            }
        }
        if (alreadyDestroyed) return this

        cancelTimer()
        val conn = socketLock.withLock {
            val c = transport
            transport = null
            c
        }
        conn?.close()
        val (queued, pendingShut) = socketLock.withLock {
            val copy = pendingWrites.toList()
            pendingWrites.clear()
            val sw = shutdownWaiter
            shutdownWaiter = null
            shutdownPending = false
            copy to sw
        }
        val abortErr = error ?: KNodeException("Socket destroyed", code = "ERR_SOCKET_DESTROYED")
        ioScope.cancel()
        if (error != null) {
            emit("error", error)
        }
        pendingShut?.reject(abortErr)
        super.dispose()
        for ((_, res) in queued) {
            res.reject(abortErr)
        }
        releaseLoopRef()
        return this
    }

    override fun closeSocket(): KNodePromise<Unit> {
        destroy()
        return KNodePromise.resolve(Unit)
    }

    override fun onConnect(listener: () -> Unit): KNodeDisposable =
        subscribe("connect", KNodeEventListener { listener() })

    override fun onTimeout(listener: () -> Unit): KNodeDisposable =
        subscribe("timeout", KNodeEventListener { listener() })

    override fun onLookup(
        listener: (err: Throwable?, address: String?, family: Int?, host: String?) -> Unit
    ): KNodeDisposable = subscribe("lookup", KNodeEventListener { args ->
        val err = args.getOrNull(0) as? Throwable
        val address = args.getOrNull(1) as? String
        val family = args.getOrNull(2) as? Int
        val host = args.getOrNull(3) as? String
        listener(err, address, family, host)
    })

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
        val (wasDestroyed, immediateConn) = socketLock.withLock {
            if (destroyedFlag) {
                true to false
            } else {
                pendingWrites.addLast(raw to resolvers)
                val shouldFlush = transport != null && !writingActive
                if (shouldFlush) writingActive = true
                false to shouldFlush
            }
        }
        if (wasDestroyed) {
            return KNodePromise.reject(KNodeException("Socket closed", code = "ERR_SOCKET_CLOSED"), loop)
        }
        if (immediateConn) {
            flushPendingWrites(loop)
        }
        return resolvers.promise
    }

    override fun finalWrite(): KNodePromise<Unit> {
        val loop = ownerLoop
        val resolvers = KNodePromise.withResolvers<Unit>(loop)
        val (action, conn) = socketLock.withLock {
            if (destroyedFlag) {
                0 to null
            } else if (pendingWrites.isNotEmpty() || writingActive || (transport == null && connectingFlag)) {
                shutdownPending = true
                shutdownWaiter = resolvers
                1 to null
            } else if (transport == null) {
                0 to null
            } else {
                shutdownPending = true
                2 to transport
            }
        }
        if (action == 0 || (action == 2 && conn == null)) {
            resolvers.resolve(Unit)
            return resolvers.promise
        }
        if (action == 1) {
            return resolvers.promise
        }
        launchShutdownWrite(loop, conn!!, resolvers)
        return resolvers.promise
    }

    private fun launchShutdownWrite(
        loop: KNodeEventLoop,
        conn: NetTransportConnection,
        resolvers: com.nexustools.knode.promise.KNodePromiseResolvers<Unit>?
    ) {
        ioScope.launch {
            try {
                conn.shutdownWrite()
                loop.enqueuePendingCallback {
                    socketLock.withLock {
                        shutdownPending = false
                        if (shutdownWaiter === resolvers) {
                            shutdownWaiter = null
                        }
                    }
                    resolvers?.resolve(Unit)
                    if (!allowHalfOpen && isEnded && !socketLock.withLock { destroyedFlag }) {
                        // Defer destroy() until after WritableState's finalizer microtask sets
                        // finishedFlag = true and resolves end() waiters.
                        loop.enqueuePendingCallback { destroy() }
                    }
                }
            } catch (err: Throwable) {
                loop.enqueuePendingCallback {
                    socketLock.withLock {
                        shutdownPending = false
                        if (shutdownWaiter === resolvers) {
                            shutdownWaiter = null
                        }
                    }
                    if (socketLock.withLock { destroyedFlag }) {
                        resolvers?.resolve(Unit)
                    } else {
                        resolvers?.reject(err)
                        destroy(err)
                    }
                }
            }
            loop.hook.wakeUp()
        }
    }

    override fun constructRead(size: Int) {
        if (socketLock.withLock { transport != null && !readerStarted }) {
            startReadLoop()
        }
    }

    override fun close(): KNodePromise<Unit> = closeSocket()

    private fun startReadLoop() {
        val conn = socketLock.withLock {
            if (readerStarted || destroyedFlag || transport == null) {
                null
            } else {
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
                        val active = socketLock.withLock {
                            shutdownPending || writingActive || pendingWrites.isNotEmpty()
                        }
                        val endInFlight = !isWritable && !isFinished && !isDisposed
                        if (!allowHalfOpen && !active && !endInFlight) {
                            destroy()
                        }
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
                var shutdownInfo: Pair<NetTransportConnection?, com.nexustools.knode.promise.KNodePromiseResolvers<Unit>?>? = null
                var checkDestroyAfterIdle = false
                val item = socketLock.withLock {
                    if (destroyedFlag || transport == null || pendingWrites.isEmpty()) {
                        writingActive = false
                        if (shutdownPending && !destroyedFlag) {
                            val sw = shutdownWaiter
                            shutdownWaiter = null
                            shutdownInfo = transport to sw
                        } else if (!allowHalfOpen && !destroyedFlag) {
                            checkDestroyAfterIdle = true
                        }
                        null
                    } else {
                        pendingWrites.removeFirst() to transport!!
                    }
                }
                if (item == null) {
                    val info = shutdownInfo
                    if (info != null) {
                        val (shutConn, sw) = info
                        if (shutConn != null) {
                            try {
                                shutConn.shutdownWrite()
                                loop.enqueuePendingCallback {
                                    socketLock.withLock { shutdownPending = false }
                                    sw?.resolve(Unit)
                                    if (!allowHalfOpen && isEnded && !socketLock.withLock { destroyedFlag }) {
                                        loop.enqueuePendingCallback { destroy() }
                                    }
                                }
                            } catch (err: Throwable) {
                                loop.enqueuePendingCallback {
                                    socketLock.withLock { shutdownPending = false }
                                    if (socketLock.withLock { destroyedFlag }) {
                                        sw?.resolve(Unit)
                                    } else {
                                        sw?.reject(err)
                                        destroy(err)
                                    }
                                }
                            }
                        } else if (sw != null) {
                            loop.enqueuePendingCallback {
                                socketLock.withLock { shutdownPending = false }
                                sw.resolve(Unit)
                            }
                        }
                        loop.hook.wakeUp()
                    } else if (checkDestroyAfterIdle) {
                        loop.enqueuePendingCallback {
                            val idle = socketLock.withLock {
                                !destroyedFlag && !shutdownPending && !writingActive && pendingWrites.isEmpty()
                            }
                            val endInFlight = !isWritable && !isFinished && !isDisposed
                            if (idle && isEnded && !endInFlight) {
                                destroy()
                            }
                        }
                        loop.hook.wakeUp()
                    }
                    break
                }
                val (pair, conn) = item
                val (bytes, resolver) = pair
                try {
                    if (bytes.isNotEmpty()) {
                        conn.writeBytes(bytes)
                    }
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
        }
    }

    private fun resetInactivityTimer() {
        cancelTimer()
        val ms = socketLock.withLock { timeoutMsValue }
        if (ms <= 0L || socketLock.withLock { destroyedFlag }) return
        val timer = ownerLoop.setTimeout(ms) {
            emit("timeout")
        }
        timer.unref()
        socketLock.withLock {
            timeoutTimer = timer
        }
    }

    private fun cancelTimer() {
        val timer = socketLock.withLock {
            val t = timeoutTimer
            timeoutTimer = null
            t
        }
        timer?.cancel()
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
