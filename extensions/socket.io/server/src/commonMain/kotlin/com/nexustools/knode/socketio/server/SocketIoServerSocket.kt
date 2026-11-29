package com.nexustools.knode.socketio.server

import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.promise.KNodePromiseResolvers
import com.nexustools.knode.socketio.common.SioEncodedPacket
import com.nexustools.knode.socketio.common.SioException
import com.nexustools.knode.socketio.common.SioPacket
import com.nexustools.knode.socketio.common.SioPacketType
import com.nexustools.knode.socketio.common.SioParser
import kotlinx.coroutines.delay

/**
 * Connected server-side Socket.IO v4 client handle scoped to a [SocketIoNamespace].
 */
open class SocketIoServerSocket internal constructor(
    val id: String,
    val namespace: SocketIoNamespace,
    val handshake: SocketIoHandshake,
    private val sendToEngine: (SioEncodedPacket) -> Unit,
    private val closeUnderlyingSession: () -> Unit,
    val eventLoop: KNodeEventLoop = namespace.eventLoop
) {
    val data: MutableMap<String, Any?> = LinkedHashMap()

    private val emitter = KNodeEventEmitter()
    private val pendingAcks = LinkedHashMap<Int, PendingServerAck>()
    private val ackHandlers = LinkedHashMap<String, MutableList<(List<Any?>, (List<Any?>) -> Unit) -> Unit>>()
    private val anyListeners = ArrayList<(String, List<Any?>) -> Unit>()
    private var nextAckId: Int = 1

    var connected: Boolean = true
        private set

    val disconnected: Boolean
        get() = !connected

    val rooms: Set<String>
        get() = namespace.roomManager.roomsOf(id)

    val broadcast: SocketIoBroadcastOperator
        get() = SocketIoBroadcastOperator(
            namespace = namespace,
            excludedSocketIds = setOf(id)
        )

    fun join(room: String): SocketIoServerSocket {
        namespace.roomManager.join(id, room)
        return this
    }

    fun join(rooms: Collection<String>): SocketIoServerSocket {
        namespace.roomManager.joinAll(id, rooms)
        return this
    }

    fun leave(room: String): SocketIoServerSocket {
        namespace.roomManager.leave(id, room)
        return this
    }

    fun to(room: String): SocketIoBroadcastOperator =
        SocketIoBroadcastOperator(
            namespace = namespace,
            targetRooms = setOf(room),
            excludedSocketIds = setOf(id)
        )

    fun to(vararg rooms: String): SocketIoBroadcastOperator =
        SocketIoBroadcastOperator(
            namespace = namespace,
            targetRooms = rooms.toSet(),
            excludedSocketIds = setOf(id)
        )

    fun inRoom(room: String): SocketIoBroadcastOperator = to(room)

    fun inRoom(vararg rooms: String): SocketIoBroadcastOperator = to(*rooms)

    fun except(room: String): SocketIoBroadcastOperator =
        SocketIoBroadcastOperator(
            namespace = namespace,
            excludedRooms = setOf(room),
            excludedSocketIds = setOf(id)
        )

    fun emit(event: String, vararg args: Any?): SocketIoServerSocket {
        if (!connected) return this
        sendEncodedPacket(
            SioParser.encodeEvent(
                event = event,
                args = args.toList(),
                namespace = namespace.name,
                ackId = null
            )
        )
        return this
    }

    fun emitWithAck(
        event: String,
        vararg args: Any?,
        timeoutMs: Long = 0L,
        callback: (error: Throwable?, responseArgs: List<Any?>) -> Unit
    ) {
        emitWithAckPromise(event, *args, timeoutMs = timeoutMs).then(
            onFulfilled = { res -> callback(null, res) },
            onRejected = { err -> callback(err, emptyList()) }
        )
    }

    fun emitWithAckPromise(
        event: String,
        vararg args: Any?,
        timeoutMs: Long = 0L
    ): KNodePromise<List<Any?>> {
        if (!connected) {
            return KNodePromise.reject(
                SioException("Cannot emitWithAck on disconnected SocketIoServerSocket $id", code = "ERR_SOCKETIO_DISCONNECTED"),
                eventLoop
            )
        }
        val ackId = nextAckId++
        val resolvers = KNodePromise.withResolvers<List<Any?>>(eventLoop)
        val timer = if (timeoutMs > 0L) {
            eventLoop.setTimeout(timeoutMs) {
                val removed = pendingAcks.remove(ackId)
                if (removed != null) {
                    removed.resolvers.reject(
                        SioException("Server ack timeout after ${timeoutMs}ms for event '$event'", code = "ERR_SOCKETIO_ACK_TIMEOUT")
                    )
                }
            }
        } else {
            null
        }
        pendingAcks[ackId] = PendingServerAck(resolvers, timer)
        sendEncodedPacket(
            SioParser.encodeEvent(
                event = event,
                args = args.toList(),
                namespace = namespace.name,
                ackId = ackId
            )
        )
        return resolvers.promise
    }

    suspend fun emitWithAckAwait(
        event: String,
        vararg args: Any?,
        timeoutMs: Long = 0L
    ): List<Any?> = awaitPromise(emitWithAckPromise(event, *args, timeoutMs = timeoutMs))

    fun disconnect(closeTransport: Boolean = false): SocketIoServerSocket {
        if (!connected) return this
        sendEncodedPacket(SioParser.encodeDisconnect(namespace.name))
        disconnectInternal("server namespace disconnect")
        if (closeTransport) {
            closeUnderlyingSession()
        }
        return this
    }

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

    fun off(event: String): SocketIoServerSocket {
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

    fun onDisconnecting(listener: (reason: String) -> Unit): KNodeDisposable =
        emitter.subscribe("disconnecting", KNodeEventListener { args ->
            val r = args.firstOrNull() as? String ?: ""
            listener(r)
        })

    fun onDisconnect(listener: (reason: String) -> Unit): KNodeDisposable =
        emitter.subscribe("disconnect", KNodeEventListener { args ->
            val r = args.firstOrNull() as? String ?: ""
            listener(r)
        })

    internal fun sendEncodedPacket(encoded: SioEncodedPacket) {
        if (!connected && encoded.textFrame.firstOrNull() != '1') return
        sendToEngine(encoded)
    }

    internal fun handleIncomingPacket(packet: SioPacket) {
        if (!connected) return
        when (packet.type) {
            SioPacketType.DISCONNECT -> {
                disconnectInternal("client namespace disconnect")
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
                            if (!replied && connected) {
                                replied = true
                                sendEncodedPacket(
                                    SioParser.encodeAck(ackId = ackId, args = replyArgs, namespace = namespace.name)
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

            else -> {
                // Handled at gateway level
            }
        }
    }

    internal fun disconnectInternal(reason: String) {
        if (!connected) return
        emitter.emit("disconnecting", reason)
        connected = false
        namespace.removeSocketInternal(this)

        val entries = pendingAcks.values.toList()
        pendingAcks.clear()
        val err = SioException("Server socket disconnected: $reason", code = "ERR_SOCKETIO_DISCONNECTED")
        for (p in entries) {
            p.timer?.cancel()
            p.resolvers.reject(err)
        }
        emitter.emit("disconnect", reason)
    }

    private suspend fun <T> awaitPromise(promise: KNodePromise<T>): T {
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

    private data class PendingServerAck(
        val resolvers: KNodePromiseResolvers<List<Any?>>,
        val timer: KNodeTimerHandle?
    )
}
