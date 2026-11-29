package com.nexustools.knode.socketio.server

import com.nexustools.knode.api.KNodeHttpServer
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.socketio.common.EioPacketType
import com.nexustools.knode.socketio.common.SioDecoder
import com.nexustools.knode.socketio.common.SioEncodedPacket
import com.nexustools.knode.socketio.common.SioPacket
import com.nexustools.knode.socketio.common.SioPacketType
import com.nexustools.knode.socketio.common.SioParser

/**
 * Full-featured Socket.IO v4 server attaching over HTTP long-polling and WebSocket upgrades
 * via [EngineIoServer], supporting multiplexed namespaces, middleware chains, rooms,
 * targeted broadcasts, acknowledgements, and binary attachments.
 */
open class SocketIoServer(
    val options: SocketIoServerOptions = SocketIoServerOptions()
) {
    val engine: EngineIoServer = EngineIoServer(options)
    val eventLoop: KNodeEventLoop = engine.eventLoop

    private val namespaces = LinkedHashMap<String, SocketIoNamespace>()
    private val defaultNamespace: SocketIoNamespace = SocketIoNamespace("/", this, eventLoop).also {
        namespaces["/"] = it
    }

    val httpServer: KNodeHttpServer
        get() = engine.httpServer

    val listening: Boolean
        get() = engine.listening

    val sockets: SocketIoNamespace
        get() = defaultNamespace

    init {
        engine.onConnection { session ->
            attachEngineSession(session)
        }
    }

    fun of(namespace: String): SocketIoNamespace {
        val normalized = SioParser.normalizeNamespace(namespace)
        return namespaces.getOrPut(normalized) {
            SocketIoNamespace(normalized, this, eventLoop)
        }
    }

    fun use(middleware: SocketIoMiddleware): SocketIoServer {
        defaultNamespace.use(middleware)
        return this
    }

    fun onConnection(listener: (SocketIoServerSocket) -> Unit): KNodeDisposable =
        defaultNamespace.onConnection(listener)

    fun to(room: String): SocketIoBroadcastOperator = defaultNamespace.to(room)

    fun to(vararg rooms: String): SocketIoBroadcastOperator = defaultNamespace.to(*rooms)

    fun inRoom(room: String): SocketIoBroadcastOperator = defaultNamespace.inRoom(room)

    fun inRoom(vararg rooms: String): SocketIoBroadcastOperator = defaultNamespace.inRoom(*rooms)

    fun except(room: String): SocketIoBroadcastOperator = defaultNamespace.except(room)

    fun emit(event: String, vararg args: Any?): SocketIoServer {
        defaultNamespace.emit(event, *args)
        return this
    }

    fun fetchSockets(): List<SocketIoServerSocket> = defaultNamespace.fetchSockets()

    fun listen(
        port: Int = options.port,
        host: String = options.host,
        callback: (() -> Unit)? = null
    ): KNodePromise<Int> = engine.listen(port, host, callback)

    suspend fun listenAwait(
        port: Int = options.port,
        host: String = options.host
    ): Int = engine.listenAwait(port, host)

    fun address(): KNodeSocketAddress? = engine.address()

    fun close(): KNodePromise<Unit> {
        for (nsp in namespaces.values.toList()) {
            nsp.disconnectSockets(closeTransport = false)
        }
        return engine.close()
    }

    suspend fun closeAwait() {
        for (nsp in namespaces.values.toList()) {
            nsp.disconnectSockets(closeTransport = false)
        }
        engine.closeAwait()
    }

    private fun attachEngineSession(session: EngineIoServerSession) {
        val decoder = SioDecoder()
        val sessionSockets = LinkedHashMap<String, SocketIoServerSocket>()

        fun sendEncoded(encoded: SioEncodedPacket) {
            if (session.state != EngineIoServerSession.State.OPEN) return
            session.sendMessage(encoded.textFrame)
            for (bin in encoded.binaryAttachments) {
                session.sendBinary(bin)
            }
        }

        session.onPacket { eioPkt ->
            if (eioPkt.type != EioPacketType.MESSAGE) return@onPacket
            val packet = try {
                decoder.addEnginePacket(eioPkt)
            } catch (err: Throwable) {
                session.closeSession(err.message ?: "parser error")
                return@onPacket
            } ?: return@onPacket

            val nsName = SioParser.normalizeNamespace(packet.namespace)
            if (packet.type == SioPacketType.CONNECT) {
                if (sessionSockets.containsKey(nsName)) {
                    return@onPacket
                }
                val nsp = of(nsName)
                val authMap = packet.dataAsMap()
                val handshake = SocketIoHandshake(
                    headers = session.headers,
                    query = session.query,
                    auth = authMap,
                    url = session.initialUrl,
                    address = session.remoteAddress,
                    secure = session.secure
                )
                nsp.acceptConnection(
                    handshake = handshake,
                    sendToEngine = ::sendEncoded,
                    closeUnderlyingSession = { session.closeSession("server disconnect") }
                ) { admittedSocket ->
                    sessionSockets[nsName] = admittedSocket
                    admittedSocket.onDisconnect {
                        sessionSockets.remove(nsName)
                    }
                }
            } else {
                val targetSocket = sessionSockets[nsName] ?: return@onPacket
                targetSocket.handleIncomingPacket(packet)
            }
        }

        session.onClose { reason ->
            val active = sessionSockets.values.toList()
            sessionSockets.clear()
            for (sock in active) {
                sock.disconnectInternal(reason.ifEmpty { "transport close" })
            }
        }
    }
}
