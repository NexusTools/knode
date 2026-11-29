package com.nexustools.knode.socketio.server

import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.socketio.common.SioEncodedPacket
import com.nexustools.knode.socketio.common.SioException
import com.nexustools.knode.socketio.common.SioParser
import com.nexustools.knode.websockets.common.WsCryptoHelper

/**
 * Multiplexed Socket.IO v4 namespace managing per-namespace [SocketIoMiddleware] chains,
 * [SocketIoRoomManager], and connected [SocketIoServerSocket]s.
 */
open class SocketIoNamespace internal constructor(
    val name: String,
    val server: SocketIoServer,
    val eventLoop: KNodeEventLoop = server.eventLoop
) {
    val roomManager: SocketIoRoomManager = SocketIoRoomManager()

    private val emitter = KNodeEventEmitter()
    private val connectedSockets = LinkedHashMap<String, SocketIoServerSocket>()
    private val middlewares = ArrayList<SocketIoMiddleware>()

    val sockets: Map<String, SocketIoServerSocket>
        get() = connectedSockets

    fun use(middleware: SocketIoMiddleware): SocketIoNamespace {
        middlewares.add(middleware)
        return this
    }

    fun to(room: String): SocketIoBroadcastOperator =
        SocketIoBroadcastOperator(namespace = this, targetRooms = setOf(room))

    fun to(vararg rooms: String): SocketIoBroadcastOperator =
        SocketIoBroadcastOperator(namespace = this, targetRooms = rooms.toSet())

    fun inRoom(room: String): SocketIoBroadcastOperator = to(room)

    fun inRoom(vararg rooms: String): SocketIoBroadcastOperator = to(*rooms)

    fun except(room: String): SocketIoBroadcastOperator =
        SocketIoBroadcastOperator(namespace = this, excludedRooms = setOf(room))

    fun emit(event: String, vararg args: Any?): SocketIoNamespace {
        SocketIoBroadcastOperator(namespace = this).emit(event, *args)
        return this
    }

    fun fetchSockets(): List<SocketIoServerSocket> =
        connectedSockets.values.filter { it.connected }

    fun allSockets(): Set<String> =
        connectedSockets.keys.toSet()

    fun socketsJoin(room: String) {
        SocketIoBroadcastOperator(namespace = this).socketsJoin(room)
    }

    fun socketsLeave(room: String) {
        SocketIoBroadcastOperator(namespace = this).socketsLeave(room)
    }

    fun disconnectSockets(closeTransport: Boolean = false) {
        SocketIoBroadcastOperator(namespace = this).disconnectSockets(closeTransport)
    }

    fun onConnection(listener: (SocketIoServerSocket) -> Unit): KNodeDisposable =
        emitter.subscribe("connection", KNodeEventListener { args ->
            val sock = args.firstOrNull() as? SocketIoServerSocket ?: return@KNodeEventListener
            listener(sock)
        })

    internal fun acceptConnection(
        handshake: SocketIoHandshake,
        sendToEngine: (SioEncodedPacket) -> Unit,
        closeUnderlyingSession: () -> Unit,
        onAdmitted: (SocketIoServerSocket) -> Unit
    ) {
        val sid = generateSocketId()
        val socket = SocketIoServerSocket(
            id = sid,
            namespace = this,
            handshake = handshake,
            sendToEngine = sendToEngine,
            closeUnderlyingSession = closeUnderlyingSession,
            eventLoop = eventLoop
        )

        val chain = middlewares.toList()
        if (chain.isEmpty()) {
            admitSocket(socket, sendToEngine, onAdmitted)
            return
        }

        fun runStep(index: Int) {
            if (index >= chain.size) {
                admitSocket(socket, sendToEngine, onAdmitted)
                return
            }
            var called = false
            try {
                chain[index].intercept(socket) { err ->
                    if (called) return@intercept
                    called = true
                    if (err != null) {
                        val extra = (err as? SioException)?.data as? Map<String, Any?>
                        sendToEngine(
                            SioParser.encodeConnectError(
                                message = err.message ?: "Unauthorized",
                                namespace = name,
                                extraData = extra
                            )
                        )
                    } else {
                        runStep(index + 1)
                    }
                }
            } catch (t: Throwable) {
                if (!called) {
                    val extra = (t as? SioException)?.data as? Map<String, Any?>
                    sendToEngine(
                        SioParser.encodeConnectError(
                            message = t.message ?: "Middleware error",
                            namespace = name,
                            extraData = extra
                        )
                    )
                }
            }
        }

        runStep(0)
    }

    internal fun removeSocketInternal(socket: SocketIoServerSocket) {
        connectedSockets.remove(socket.id)
        roomManager.leaveAll(socket.id)
    }

    private fun admitSocket(
        socket: SocketIoServerSocket,
        sendToEngine: (SioEncodedPacket) -> Unit,
        onAdmitted: (SocketIoServerSocket) -> Unit
    ) {
        connectedSockets[socket.id] = socket
        roomManager.join(socket.id, socket.id)
        onAdmitted(socket)
        sendToEngine(
            SioParser.encodeConnect(
                namespace = name,
                auth = mapOf("sid" to socket.id)
            )
        )
        emitter.emit("connection", socket)
    }

    private fun generateSocketId(): String =
        WsCryptoHelper.randomBytes(12).toString(KNodeBufferEncoding.BASE64URL)
}
