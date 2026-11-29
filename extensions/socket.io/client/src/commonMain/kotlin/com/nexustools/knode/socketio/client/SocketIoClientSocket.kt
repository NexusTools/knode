package com.nexustools.knode.socketio.client

import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.promise.KNodePromiseResolvers
import com.nexustools.knode.socketio.common.SioException
import com.nexustools.knode.socketio.common.SioPacket
import com.nexustools.knode.socketio.common.SioPacketType
import com.nexustools.knode.socketio.common.SioParser
import kotlinx.coroutines.delay

/**
 * Namespace-scoped Socket.IO v4 client socket supporting event subscriptions, buffered/volatile
 * emits, bidirectional acknowledgements with timeouts, and binary attachments.
 */
open class SocketIoClientSocket internal constructor(
    val manager: SocketIoManager,
    val namespace: String,
    var auth: Map<String, Any?> = emptyMap()
) {
    val eventLoop: KNodeEventLoop = manager.eventLoop

    private val emitter = KNodeEventEmitter()
    private val sendBuffer = ArrayDeque<SioPacket>()
    private val pendingAcks = LinkedHashMap<Int, PendingAck>()
    private val ackHandlers = LinkedHashMap<String, MutableList<(List<Any?>, (List<Any?>) -> Unit) -> Unit>>()
    private val anyListeners = ArrayList<(String, List<Any?>) -> Unit>()
    private var nextAckId: Int = 1

    private var connectResolvers: KNodePromiseResolvers<SocketIoClientSocket>? = null
    private var manualDisconnect = false

    var id: String? = null
        private set

    var connected: Boolean = false
        private set

    var active: Boolean = false
        private set

    val disconnected: Boolean
        get() = !connected

    fun connect(): SocketIoClientSocket {
        if (connected) return this
        manualDisconnect = false
        active = true
        manager.activateSocket(this)
        if (manager.isEngineOpen()) {
            sendConnectPacket()
        } else {
            manager.openIfNeeded()
        }
        return this
    }

    fun connectAsync(): KNodePromise<SocketIoClientSocket> {
        if (connected) return KNodePromise.resolve(this, eventLoop)
        val existing = connectResolvers
        if (existing != null) {
            connect()
            return existing.promise
        }
        val resolvers = KNodePromise.withResolvers<SocketIoClientSocket>(eventLoop)
        connectResolvers = resolvers
        connect()
        return resolvers.promise
    }

    suspend fun connectAwait(): SocketIoClientSocket =
        awaitPromise(connectAsync())

    fun disconnect(): SocketIoClientSocket {
        manualDisconnect = true
        active = false
        if (connected) {
            manager.sendSioPacket(SioParser.encodeDisconnect(namespace))
        }
        onNamespaceDisconnected("io client disconnect")
        manager.deactivateSocket(this)
        return this
    }

    fun volatile(): SocketIoEmitBuilder =
        SocketIoEmitBuilder(socket = this, volatileFlag = true)

    fun timeout(timeoutMs: Long): SocketIoEmitBuilder =
        SocketIoEmitBuilder(socket = this, volatileFlag = false, timeoutMs = timeoutMs.coerceAtLeast(0L))

    fun emit(event: String, vararg args: Any?): SocketIoClientSocket {
        emitInternal(event = event, args = args.toList(), volatileFlag = false)
        return this
    }

    fun emitWithAck(
        event: String,
        vararg args: Any?,
        timeoutMs: Long? = null,
        callback: (error: Throwable?, responseArgs: List<Any?>) -> Unit
    ) {
        emitWithAckInternal(event, args.toList(), volatileFlag = false, timeoutMs = timeoutMs).then(
            onFulfilled = { res -> callback(null, res) },
            onRejected = { err -> callback(err, emptyList()) }
        )
    }

    fun emitWithAckPromise(
        event: String,
        vararg args: Any?,
        timeoutMs: Long? = null
    ): KNodePromise<List<Any?>> =
        emitWithAckInternal(event, args.toList(), volatileFlag = false, timeoutMs = timeoutMs)

    suspend fun emitWithAckAwait(
        event: String,
        vararg args: Any?,
        timeoutMs: Long? = null
    ): List<Any?> =
        awaitPromise(emitWithAckPromise(event, *args, timeoutMs = timeoutMs))

    fun on(event: String, listener: (List<Any?>) -> Unit): KNodeDisposable =
        emitter.subscribe("sio:$event", KNodeEventListener { args ->
            @Suppress("UNCHECKED_CAST")
            val list = args.firstOrNull() as? List<Any?> ?: emptyList()
            listener(list)
        })

    fun once(event: String, listener: (List<Any?>) -> Unit): KNodeDisposable {
        val wrapped = KNodeEventListener { args ->
            @Suppress("UNCHECKED_CAST")
            val list = args.firstOrNull() as? List<Any?> ?: emptyList()
            listener(list)
        }
        emitter.once("sio:$event", wrapped)
        return object : KNodeDisposable {
            override var isDisposed: Boolean = false
            override fun dispose() {
                if (isDisposed) return
                isDisposed = true
                emitter.removeListener("sio:$event", wrapped)
            }
        }
    }

    fun off(event: String): SocketIoClientSocket {
        emitter.removeAllListeners("sio:$event")
        ackHandlers.remove(event)
        return this
    }

    fun onWithAck(
        event: String,
        listener: (args: List<Any?>, reply: (List<Any?>) -> Unit) -> Unit
    ): KNodeDisposable {
        val list = ackHandlers.getOrPut(event) { ArrayList() }
        list.add(listener)
        return object : KNodeDisposable {
            override var isDisposed: Boolean = false
            override fun dispose() {
                if (isDisposed) return
                isDisposed = true
                ackHandlers[event]?.remove(listener)
            }
        }
    }

    fun onAny(listener: (event: String, args: List<Any?>) -> Unit): KNodeDisposable {
        anyListeners.add(listener)
        return object : KNodeDisposable {
            override var isDisposed: Boolean = false
            override fun dispose() {
                if (isDisposed) return
                isDisposed = true
                anyListeners.remove(listener)
            }
        }
    }

    fun onConnect(listener: () -> Unit): KNodeDisposable =
        emitter.subscribe("connect", KNodeEventListener { listener() })

    fun onDisconnect(listener: (reason: String) -> Unit): KNodeDisposable =
        emitter.subscribe("disconnect", KNodeEventListener { args ->
            val r = args.firstOrNull() as? String ?: ""
            listener(r)
        })

    fun onConnectError(listener: (Throwable) -> Unit): KNodeDisposable =
        emitter.subscribe("connect_error", KNodeEventListener { args ->
            val err = args.firstOrNull() as? Throwable
            if (err != null) listener(err)
        })

    fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        emitter.subscribe("error", KNodeEventListener { args ->
            val err = args.firstOrNull() as? Throwable
            if (err != null) listener(err)
        })

    internal fun emitInternal(event: String, args: List<Any?>, volatileFlag: Boolean): Boolean {
        val payload = ArrayList<Any?>(1 + args.size).apply {
            add(event)
            addAll(args)
        }
        val packet = SioPacket(
            type = SioPacketType.EVENT,
            namespace = namespace,
            id = null,
            data = payload
        )
        if (volatileFlag) {
            if (!connected || !manager.isEngineWritable()) {
                return false
            }
            manager.sendSioPacket(SioParser.encode(packet))
            return true
        }
        if (connected && manager.isEngineOpen()) {
            manager.sendSioPacket(SioParser.encode(packet))
        } else {
            sendBuffer.addLast(packet)
        }
        return true
    }

    internal fun emitWithAckInternal(
        event: String,
        args: List<Any?>,
        volatileFlag: Boolean,
        timeoutMs: Long?
    ): KNodePromise<List<Any?>> {
        val effectiveTimeout = timeoutMs ?: manager.options.ackTimeoutMs
        val resolvers = KNodePromise.withResolvers<List<Any?>>(eventLoop)
        if (volatileFlag && (!connected || !manager.isEngineWritable())) {
            resolvers.reject(
                SioException("Volatile emit dropped because Socket.IO socket is not ready", code = "ERR_SOCKETIO_VOLATILE_DROPPED")
            )
            return resolvers.promise
        }

        val ackId = nextAckId++
        val timer = if (effectiveTimeout > 0L) {
            eventLoop.setTimeout(effectiveTimeout) {
                val removed = pendingAcks.remove(ackId)
                if (removed != null) {
                    removed.resolvers.reject(
                        SioException(
                            message = "Socket.IO ack timeout after ${effectiveTimeout}ms for event '$event' (ackId=$ackId)",
                            code = "ERR_SOCKETIO_ACK_TIMEOUT"
                        )
                    )
                }
            }
        } else {
            null
        }

        pendingAcks[ackId] = PendingAck(resolvers, timer)

        val payload = ArrayList<Any?>(1 + args.size).apply {
            add(event)
            addAll(args)
        }
        val packet = SioPacket(
            type = SioPacketType.EVENT,
            namespace = namespace,
            id = ackId,
            data = payload
        )
        if (connected && manager.isEngineOpen()) {
            manager.sendSioPacket(SioParser.encode(packet))
        } else {
            sendBuffer.addLast(packet)
        }
        return resolvers.promise
    }

    internal fun onEngineOpen() {
        if (active && !manualDisconnect) {
            sendConnectPacket()
        }
    }

    internal fun handlePacket(packet: SioPacket) {
        when (packet.type) {
            SioPacketType.CONNECT -> {
                val sid = packet.dataAsMap()["sid"] as? String
                id = sid ?: manager.engineSocketId
                connected = true
                flushSendBuffer()
                val res = connectResolvers
                connectResolvers = null
                emitter.emit("connect")
                res?.resolve(this)
            }

            SioPacketType.DISCONNECT -> {
                onNamespaceDisconnected("io server disconnect")
            }

            SioPacketType.EVENT, SioPacketType.BINARY_EVENT -> {
                val eventName = packet.eventName() ?: return
                val args = packet.eventArgs()
                val ackId = packet.id
                for (anyListener in anyListeners.toList()) {
                    anyListener(eventName, args)
                }
                emitter.emit("sio:$eventName", args)
                if (ackId != null) {
                    val handlers = ackHandlers[eventName]?.toList().orEmpty()
                    if (handlers.isNotEmpty()) {
                        var replied = false
                        val replyFn: (List<Any?>) -> Unit = { replyArgs ->
                            if (!replied) {
                                replied = true
                                manager.sendSioPacket(
                                    SioParser.encodeAck(ackId = ackId, args = replyArgs, namespace = namespace)
                                )
                            }
                        }
                        handlers.first().invoke(args, replyFn)
                    }
                }
            }

            SioPacketType.ACK, SioPacketType.BINARY_ACK -> {
                val ackId = packet.id ?: return
                val pending = pendingAcks.remove(ackId) ?: return
                pending.timer?.cancel()
                pending.resolvers.resolve(packet.dataAsList())
            }

            SioPacketType.CONNECT_ERROR -> {
                val map = packet.dataAsMap()
                val msg = map["message"] as? String ?: "Socket.IO connection error"
                val extra = map["data"]
                val err = SioException(
                    message = msg,
                    code = "ERR_SOCKETIO_CONNECT_ERROR",
                    data = extra
                )
                connected = false
                val res = connectResolvers
                connectResolvers = null
                res?.reject(err)
                emitter.emit("connect_error", err)
            }
        }
    }

    internal fun onNamespaceDisconnected(reason: String, cause: Throwable? = null) {
        val wasConnected = connected
        connected = false
        id = null
        val res = connectResolvers
        if (!active && res != null) {
            connectResolvers = null
            res.reject(
                cause ?: SioException("Disconnected while connecting: $reason", code = "ERR_SOCKETIO_DISCONNECTED")
            )
        }
        cancelAllPendingAcks(reason)
        if (wasConnected) {
            emitter.emit("disconnect", reason)
        }
    }

    internal fun notifyConnectError(error: Throwable) {
        val res = connectResolvers
        connectResolvers = null
        res?.reject(error)
        emitter.emit("connect_error", error)
    }

    internal suspend fun <T> awaitPromise(promise: KNodePromise<T>): T {
        if (eventLoop.isRunning) {
            return promise.await()
        }
        var settled = false
        var value: T? = null
        var failure: Throwable? = null
        promise.then(
            onFulfilled = { v ->
                value = v
                settled = true
            },
            onRejected = { err ->
                failure = err
                settled = true
            }
        )
        while (!settled) {
            if (!eventLoop.runOnce()) {
                delay(2)
            }
        }
        failure?.let { throw it }
        @Suppress("UNCHECKED_CAST")
        return value as T
    }

    private fun sendConnectPacket() {
        manager.sendSioPacket(SioParser.encodeConnect(namespace, auth))
    }

    private fun flushSendBuffer() {
        while (sendBuffer.isNotEmpty() && connected && manager.isEngineOpen()) {
            val pkt = sendBuffer.removeFirst()
            manager.sendSioPacket(SioParser.encode(pkt))
        }
    }

    private fun cancelAllPendingAcks(reason: String) {
        if (pendingAcks.isEmpty()) return
        val entries = pendingAcks.values.toList()
        pendingAcks.clear()
        val err = SioException("Pending acknowledgement cancelled: $reason", code = "ERR_SOCKETIO_DISCONNECTED")
        for (pending in entries) {
            pending.timer?.cancel()
            pending.resolvers.reject(err)
        }
    }

    private data class PendingAck(
        val resolvers: KNodePromiseResolvers<List<Any?>>,
        val timer: KNodeTimerHandle?
    )
}
