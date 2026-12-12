package com.nexustools.knode.modules.dgram

import com.nexustools.knode.api.KNodeDgramSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeDgramOptions
import com.nexustools.knode.model.KNodeDgramRemoteInfo
import com.nexustools.knode.model.KNodeDgramSocketType
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.runtime.knodeBlockingIoDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Node.js-compatible [KNodeDgramSocket] UDP4/UDP6 datagram socket with broadcast and multicast support.
 */
open class DgramSocket internal constructor(
    private val backend: DgramPlatformBackend,
    private val type: KNodeDgramSocketType,
    private val options: KNodeDgramOptions
) : KNodeEventEmitter(), KNodeDgramSocket {
    private val lock = KNodePlatformLock()
    private val ioScope = CoroutineScope(SupervisorJob() + knodeBlockingIoDispatcher + CoroutineExceptionHandler { _, _ -> })
    private val loop = KNodeEventLoop.current()
    private var handle: DgramSocketHandle? = null
    private var boundFlag = false
    private var closedFlag = false
    private var reffedFlag = true
    private var refHeld = false
    private var recvStarted = false

    override val isDisposed: Boolean
        get() = lock.withLock { closedFlag }

    init {
        options.signal?.let { sig ->
            if (sig.aborted) {
                closedFlag = true
            } else {
                sig.addAbortListener { close() }
            }
        }
    }

    override fun bind(port: Int, address: String?): KNodePromise<KNodeSocketAddress> {
        val resolvers = KNodePromise.withResolvers<KNodeSocketAddress>(loop)
        if (lock.withLock { closedFlag }) {
            resolvers.reject(KNodeException("Socket is already closed", code = "ERR_SOCKET_DGRAM_NOT_RUNNING"))
            return resolvers.promise
        }
        val h = ensureOpenHandle()
        acquireLoopRef()
        ioScope.launch {
            try {
                h.bind(port, address)
                val bound = h.boundAddress
                lock.withLock { boundFlag = true }
                startReceiveLoopIfNeeded(h)
                loop.dispatchCallback {
                    emit("listening")
                    resolvers.resolve(bound)
                }
            } catch (err: Throwable) {
                loop.dispatchCallback {
                    try {
                        if (listenerCount("error") > 0) {
                            emit("error", err)
                        }
                    } finally {
                        resolvers.reject(err)
                    }
                }
            }
            loop.hook.wakeUp()
        }
        return resolvers.promise
    }

    override fun send(
        message: KNodeBuffer,
        offset: Int,
        length: Int,
        port: Int,
        address: String
    ): KNodePromise<Int> {
        if (offset < 0 || length < 0 || offset + length > message.length) {
            throw KNodeException("Invalid send slice offset=$offset length=$length size=${message.length}", code = "ERR_OUT_OF_RANGE")
        }
        val resolvers = KNodePromise.withResolvers<Int>(loop)
        if (lock.withLock { closedFlag }) {
            resolvers.reject(KNodeException("Socket is already closed", code = "ERR_SOCKET_DGRAM_NOT_RUNNING"))
            return resolvers.promise
        }
        val h = ensureOpenHandle()
        val payload = message.subarray(offset, offset + length).toByteArray()
        acquireLoopRef()
        ioScope.launch {
            try {
                if (!lock.withLock { boundFlag }) {
                    h.bind(0, null)
                    lock.withLock { boundFlag = true }
                    startReceiveLoopIfNeeded(h)
                    loop.dispatchCallback { emit("listening") }
                }
                val sent = h.send(payload, port, address)
                loop.dispatchCallback { resolvers.resolve(sent) }
            } catch (err: Throwable) {
                loop.dispatchCallback {
                    try {
                        if (listenerCount("error") > 0) {
                            emit("error", err)
                        }
                    } finally {
                        resolvers.reject(err)
                    }
                }
            }
            loop.hook.wakeUp()
        }
        return resolvers.promise
    }

    override fun close(): KNodePromise<Unit> {
        val (toClose, wasClosed) = lock.withLock {
            if (closedFlag) {
                null to true
            } else {
                closedFlag = true
                boundFlag = false
                val h = handle
                handle = null
                h to false
            }
        }
        if (wasClosed) return KNodePromise.resolve(Unit, loop)
        toClose?.close()
        ioScope.cancel()
        releaseLoopRef()
        val resolvers = KNodePromise.withResolvers<Unit>(loop)
        loop.dispatchCallback {
            emit("close")
            resolvers.resolve(Unit)
        }
        loop.hook.wakeUp()
        return resolvers.promise
    }

    override fun address(): KNodeSocketAddress =
        lock.withLock { handle }?.boundAddress
            ?: throw KNodeException("Socket is not bound", code = "EBADF")

    override fun setBroadcast(flag: Boolean) {
        ensureBoundOrOpen().setBroadcast(flag)
    }

    override fun setTTL(ttl: Int) {
        ensureBoundOrOpen().setTTL(ttl)
    }

    override fun setMulticastTTL(ttl: Int) {
        ensureBoundOrOpen().setMulticastTTL(ttl)
    }

    override fun setMulticastLoopback(flag: Boolean) {
        ensureBoundOrOpen().setMulticastLoopback(flag)
    }

    override fun addMembership(multicastAddress: String, multicastInterface: String?) {
        ensureBoundOrOpen().addMembership(multicastAddress, multicastInterface)
    }

    override fun dropMembership(multicastAddress: String, multicastInterface: String?) {
        ensureBoundOrOpen().dropMembership(multicastAddress, multicastInterface)
    }

    override fun ref(): KNodeDgramSocket {
        lock.withLock {
            reffedFlag = true
            if (!closedFlag && handle != null && !refHeld) {
                refHeld = true
                loop.addRef()
            }
        }
        return this
    }

    override fun unref(): KNodeDgramSocket {
        lock.withLock {
            reffedFlag = false
            if (refHeld) {
                refHeld = false
                loop.removeRef()
            }
        }
        return this
    }

    override fun onMessage(listener: (KNodeBuffer, KNodeDgramRemoteInfo) -> Unit): KNodeDisposable =
        subscribe("message", KNodeEventListener { args ->
            val msg = args.getOrNull(0) as? KNodeBuffer ?: return@KNodeEventListener
            val info = args.getOrNull(1) as? KNodeDgramRemoteInfo ?: return@KNodeEventListener
            listener(msg, info)
        })

    override fun onListening(listener: () -> Unit): KNodeDisposable =
        subscribe("listening", KNodeEventListener { listener() })

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        subscribe("error", KNodeEventListener { args ->
            val err = args.firstOrNull() as? Throwable ?: return@KNodeEventListener
            listener(err)
        })

    override fun onClose(listener: () -> Unit): KNodeDisposable =
        subscribe("close", KNodeEventListener { listener() })

    override fun dispose() {
        close()
    }

    private fun ensureOpenHandle(): DgramSocketHandle {
        lock.withLock { handle }?.let { return it }
        val opened = backend.openSocket(type, options)
        val won = lock.withLock {
            if (closedFlag || handle != null) false else {
                handle = opened
                true
            }
        }
        if (won) return opened
        opened.close()
        return lock.withLock { handle }
            ?: throw KNodeException("Socket is closed", code = "ERR_SOCKET_DGRAM_NOT_RUNNING")
    }

    private fun ensureBoundOrOpen(): DgramSocketHandle {
        if (lock.withLock { closedFlag }) {
            throw KNodeException("Socket is closed", code = "ERR_SOCKET_DGRAM_NOT_RUNNING")
        }
        return ensureOpenHandle()
    }

    private fun startReceiveLoopIfNeeded(h: DgramSocketHandle) {
        val start = lock.withLock {
            if (recvStarted || closedFlag) false else {
                recvStarted = true
                true
            }
        }
        if (!start) return
        ioScope.launch {
            h.recvLoop(
                onPacket = { data, rinfo ->
                    if (!lock.withLock { closedFlag }) {
                        loop.dispatchCallback {
                            emit("message", KNodeBuffer.from(data), rinfo)
                        }
                        loop.hook.wakeUp()
                    }
                },
                onError = { err ->
                    if (!lock.withLock { closedFlag }) {
                        loop.dispatchCallback {
                            if (listenerCount("error") > 0) {
                                emit("error", err)
                            }
                        }
                        loop.hook.wakeUp()
                    }
                }
            )
        }
    }

    private fun acquireLoopRef() {
        lock.withLock {
            if (reffedFlag && !refHeld && !closedFlag) {
                refHeld = true
                loop.addRef()
            }
        }
    }

    private fun releaseLoopRef() {
        val rel = lock.withLock {
            if (refHeld) {
                refHeld = false
                true
            } else {
                false
            }
        }
        if (rel) loop.removeRef()
    }
}
