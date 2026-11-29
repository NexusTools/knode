package com.nexustools.knode.socketio.server

import com.nexustools.knode.api.KNodeHttpIncomingMessage
import com.nexustools.knode.api.KNodeHttpServerResponse
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.socketio.common.EioCodec
import com.nexustools.knode.socketio.common.EioPacket
import com.nexustools.knode.socketio.common.EioPacketType
import com.nexustools.knode.socketio.common.OpenPayload
import com.nexustools.knode.socketio.common.SioException
import com.nexustools.knode.websockets.common.WsCloseCode
import com.nexustools.knode.websockets.server.WebSocketConnection

/**
 * Server-side Engine.IO v4 client session handling HTTP long-polling (`\x1e` batching),
 * WebSocket attachment & `2probe`/`3probe`/`5` upgrade, and server-initiated PING/PONG heartbeats.
 */
internal class EngineIoServerSession(
    val sid: String,
    val options: SocketIoServerOptions,
    val eventLoop: KNodeEventLoop,
    val initialUrl: String,
    val headers: Map<String, String>,
    val query: Map<String, String>,
    val remoteAddress: String?,
    val secure: Boolean
) : KNodeEventEmitter() {
    enum class State {
        OPEN,
        CLOSING,
        CLOSED
    }

    var state: State = State.OPEN
        private set

    var transportName: String = "polling"
        private set

    private val sendQueue = ArrayDeque<EioPacket>()
    private var initialOpenSent = false
    private var pendingPollRes: KNodeHttpServerResponse? = null
    private var wsConnection: WebSocketConnection? = null
    private var upgradingWs: WebSocketConnection? = null
    private var pingIntervalTimer: KNodeTimerHandle? = null
    private var pingTimeoutTimer: KNodeTimerHandle? = null
    private var awaitPong = false

    val openPayload: OpenPayload = OpenPayload(
        sid = sid,
        upgrades = if (options.allowUpgrades && options.transports.contains("websocket")) {
            listOf("websocket")
        } else {
            emptyList()
        },
        pingInterval = options.pingIntervalMs,
        pingTimeout = options.pingTimeoutMs,
        maxPayload = options.maxHttpBufferSize
    )

    fun handlePollGet(req: KNodeHttpIncomingMessage, res: KNodeHttpServerResponse) {
        if (state != State.OPEN) {
            writeErrorResponse(res, 400, 1, "Session already closed")
            return
        }
        applyCorsHeaders(req, res)
        res.setHeader("Content-Type", "text/plain; charset=utf-8")
        res.setHeader("Cache-Control", "no-store")

        if (!initialOpenSent) {
            initialOpenSent = true
            transportName = "polling"
            val initialPackets = ArrayList<EioPacket>()
            initialPackets.add(EioPacket.text(EioPacketType.OPEN, openPayload.toJson()))
            while (sendQueue.isNotEmpty()) {
                initialPackets.add(sendQueue.removeFirst())
            }
            val encoded = EioCodec.encodePayload(initialPackets)
            res.statusCode = 200
            res.end(KNodeBuffer.from(encoded, KNodeBufferEncoding.UTF8))
            scheduleNextPing()
            return
        }

        if (upgradingWs != null) {
            // Unblock poll loop cleanly while WebSocket upgrade is in progress
            res.statusCode = 200
            res.end(KNodeBuffer.from(EioCodec.encodePacketToString(EioPacket.simple(EioPacketType.NOOP)), KNodeBufferEncoding.UTF8))
            return
        }

        if (sendQueue.isNotEmpty()) {
            flushQueueToPollResponse(res)
            return
        }

        val previousPoll = pendingPollRes
        if (previousPoll != null && !previousPoll.isFinished) {
            pendingPollRes = null
            previousPoll.statusCode = 200
            previousPoll.end(
                KNodeBuffer.from(EioCodec.encodePacketToString(EioPacket.simple(EioPacketType.NOOP)), KNodeBufferEncoding.UTF8)
            )
        }
        pendingPollRes = res
        res.onClose {
            if (pendingPollRes === res) {
                pendingPollRes = null
            }
        }
    }

    fun handlePollPost(bodyText: String, req: KNodeHttpIncomingMessage, res: KNodeHttpServerResponse) {
        if (state != State.OPEN) {
            writeErrorResponse(res, 400, 1, "Session already closed")
            return
        }
        applyCorsHeaders(req, res)
        val packets = try {
            EioCodec.decodePayload(bodyText)
        } catch (t: Throwable) {
            writeErrorResponse(res, 400, 2, t.message ?: "Bad Engine.IO payload")
            return
        }
        for (pkt in packets) {
            if (state != State.OPEN) break
            handleClientPacket(pkt)
        }
        res.statusCode = 200
        res.setHeader("Content-Type", "text/plain; charset=utf-8")
        res.end(KNodeBuffer.from("ok", KNodeBufferEncoding.UTF8))
    }

    fun attachWebSocket(conn: WebSocketConnection, directWithoutPolling: Boolean) {
        if (state != State.OPEN) {
            conn.close(WsCloseCode.GOING_AWAY.code, "Session closed")
            return
        }

        if (directWithoutPolling) {
            initialOpenSent = true
            transportName = "websocket"
            wsConnection = conn
            attachActiveWsHandlers(conn)
            sendOnWs(conn, EioPacket.text(EioPacketType.OPEN, openPayload.toJson()))
            while (sendQueue.isNotEmpty()) {
                sendOnWs(conn, sendQueue.removeFirst())
            }
            scheduleNextPing()
            return
        }

        // Upgrade path on existing polling session
        upgradingWs = conn
        var upgraded = false
        conn.onMessage { msg ->
            if (upgraded) {
                val pkt = try {
                    if (msg.isBinary) {
                        EioCodec.decodeBinaryPacket(msg.asByteArray())
                    } else {
                        EioCodec.decodePacket(msg.asText())
                    }
                } catch (err: Throwable) {
                    if (listenerCount("error") > 0) emit("error", err)
                    return@onMessage
                }
                handleClientPacket(pkt)
                return@onMessage
            }

            if (msg.isBinary) return@onMessage
            val pkt = try {
                EioCodec.decodePacket(msg.asText())
            } catch (err: Throwable) {
                if (listenerCount("error") > 0) emit("error", err)
                if (upgradingWs === conn) upgradingWs = null
                conn.close(WsCloseCode.PROTOCOL_ERROR.code, err.message ?: "Invalid probe packet")
                return@onMessage
            }
            when (pkt.type) {
                EioPacketType.PING -> {
                    if (pkt.textData == "probe") {
                        sendOnWs(conn, EioPacket.pong("probe"))
                        // Flush any waiting HTTP poll request with NOOP so client finishes pausing polling
                        val poll = pendingPollRes
                        if (poll != null && !poll.isFinished) {
                            pendingPollRes = null
                            poll.statusCode = 200
                            poll.end(
                                KNodeBuffer.from(
                                    EioCodec.encodePacketToString(EioPacket.simple(EioPacketType.NOOP)),
                                    KNodeBufferEncoding.UTF8
                                )
                            )
                        }
                    }
                }
                EioPacketType.UPGRADE -> {
                    upgraded = true
                    upgradingWs = null
                    wsConnection = conn
                    transportName = "websocket"
                    val stalePoll = pendingPollRes
                    if (stalePoll != null && !stalePoll.isFinished) {
                        pendingPollRes = null
                        stalePoll.statusCode = 200
                        stalePoll.end(
                            KNodeBuffer.from(
                                EioCodec.encodePacketToString(EioPacket.simple(EioPacketType.NOOP)),
                                KNodeBufferEncoding.UTF8
                            )
                        )
                    }
                    while (sendQueue.isNotEmpty()) {
                        sendOnWs(conn, sendQueue.removeFirst())
                    }
                    emit("upgrade", "websocket")
                }
                else -> {
                    // Ignore other probe-phase frames
                }
            }
        }
        conn.onError { err ->
            if (!upgraded) {
                if (upgradingWs === conn) upgradingWs = null
            } else {
                if (listenerCount("error") > 0) emit("error", err)
            }
        }
        conn.onClose { _, _, _ ->
            if (!upgraded) {
                if (upgradingWs === conn) upgradingWs = null
            } else if (wsConnection === conn) {
                wsConnection = null
                closeSession("transport close")
            }
        }
    }

    fun sendPacket(packet: EioPacket) {
        if (state != State.OPEN) return
        val ws = wsConnection
        if (ws != null && ws.isOpen && upgradingWs == null) {
            sendOnWs(ws, packet)
            return
        }
        sendQueue.addLast(packet)
        if (upgradingWs == null) {
            val poll = pendingPollRes
            if (poll != null && !poll.isFinished) {
                pendingPollRes = null
                flushQueueToPollResponse(poll)
            }
        }
    }

    fun sendMessage(text: String) {
        sendPacket(EioPacket.message(text))
    }

    fun sendBinary(bytes: ByteArray) {
        sendPacket(EioPacket.binaryMessage(bytes))
    }

    fun closeSession(reason: String = "forced close", sendClosePacket: Boolean = true) {
        if (state == State.CLOSED) return
        state = State.CLOSED
        cancelHeartbeatTimers()

        val poll = pendingPollRes
        pendingPollRes = null
        if (poll != null && !poll.isFinished) {
            val closeText = if (sendClosePacket) {
                EioCodec.encodePacketToString(EioPacket.simple(EioPacketType.CLOSE))
            } else {
                ""
            }
            poll.statusCode = 200
            poll.end(KNodeBuffer.from(closeText, KNodeBufferEncoding.UTF8))
        }

        val ws = wsConnection
        wsConnection = null
        if (ws != null && ws.isOpen) {
            if (sendClosePacket) {
                sendOnWs(ws, EioPacket.simple(EioPacketType.CLOSE))
            }
            ws.close(WsCloseCode.NORMAL_CLOSURE.code, reason)
        }
        val upg = upgradingWs
        upgradingWs = null
        upg?.close(WsCloseCode.GOING_AWAY.code, reason)
        sendQueue.clear()
        emit("close", reason)
    }

    fun onPacket(listener: (EioPacket) -> Unit): KNodeDisposable =
        subscribe("packet", KNodeEventListener { args ->
            val p = args.firstOrNull() as? EioPacket
            if (p != null) listener(p)
        })

    fun onClose(listener: (reason: String) -> Unit): KNodeDisposable =
        subscribe("close", KNodeEventListener { args ->
            val r = args.firstOrNull() as? String ?: ""
            listener(r)
        })

    private fun attachActiveWsHandlers(conn: WebSocketConnection) {
        conn.onMessage { msg ->
            if (state != State.OPEN) return@onMessage
            val pkt = try {
                if (msg.isBinary) {
                    EioCodec.decodeBinaryPacket(msg.asByteArray())
                } else {
                    EioCodec.decodePacket(msg.asText())
                }
            } catch (err: Throwable) {
                if (listenerCount("error") > 0) emit("error", err)
                return@onMessage
            }
            handleClientPacket(pkt)
        }
        conn.onError { err ->
            if (listenerCount("error") > 0) emit("error", err)
        }
        conn.onClose { _, _, _ ->
            if (wsConnection === conn) {
                wsConnection = null
                closeSession("transport close", sendClosePacket = false)
            }
        }
    }

    private fun handleClientPacket(pkt: EioPacket) {
        when (pkt.type) {
            EioPacketType.PONG -> {
                if (awaitPong) {
                    awaitPong = false
                    cancelPingTimeoutTimer()
                    scheduleNextPing()
                }
            }
            EioPacketType.PING -> {
                sendPacket(EioPacket.pong(pkt.textData))
            }
            EioPacketType.CLOSE -> {
                closeSession("client close", sendClosePacket = false)
            }
            else -> {
                emit("packet", pkt)
            }
        }
    }

    private fun sendOnWs(conn: WebSocketConnection, packet: EioPacket) {
        val bin = packet.binaryData
        if (bin != null) {
            conn.send(bin)
        } else {
            conn.send(EioCodec.encodePacketToString(packet))
        }
    }

    private fun flushQueueToPollResponse(res: KNodeHttpServerResponse) {
        val batch = ArrayList<EioPacket>(sendQueue.size)
        while (sendQueue.isNotEmpty()) {
            batch.add(sendQueue.removeFirst())
        }
        val encoded = EioCodec.encodePayload(batch)
        res.statusCode = 200
        res.end(KNodeBuffer.from(encoded, KNodeBufferEncoding.UTF8))
    }

    private fun scheduleNextPing() {
        pingIntervalTimer?.cancel()
        if (state != State.OPEN) return
        pingIntervalTimer = eventLoop.setTimeout(options.pingIntervalMs) {
            pingIntervalTimer = null
            if (state != State.OPEN) return@setTimeout
            awaitPong = true
            sendPacket(EioPacket.ping())
            startPingTimeoutTimer()
        }
    }

    private fun startPingTimeoutTimer() {
        cancelPingTimeoutTimer()
        if (state != State.OPEN) return
        pingTimeoutTimer = eventLoop.setTimeout(options.pingTimeoutMs) {
            pingTimeoutTimer = null
            if (awaitPong && state == State.OPEN) {
                closeSession("ping timeout", sendClosePacket = false)
            }
        }
    }

    private fun cancelPingTimeoutTimer() {
        pingTimeoutTimer?.cancel()
        pingTimeoutTimer = null
    }

    private fun cancelHeartbeatTimers() {
        pingIntervalTimer?.cancel()
        pingIntervalTimer = null
        cancelPingTimeoutTimer()
    }

    internal fun applyCorsHeaders(req: KNodeHttpIncomingMessage, res: KNodeHttpServerResponse) {
        val origin = options.corsAllowOrigin ?: return
        val effectiveOrigin = if (origin == "*") {
            req.headers["origin"] ?: "*"
        } else {
            origin
        }
        res.setHeader("Access-Control-Allow-Origin", effectiveOrigin)
        res.setHeader("Access-Control-Allow-Credentials", "true")
    }

    companion object {
        fun writeErrorResponse(res: KNodeHttpServerResponse, statusCode: Int, errorCode: Int, message: String) {
            val body = """{"code":$errorCode,"message":"${message.replace("\"", "\\\"")}"}"""
            res.statusCode = statusCode
            res.setHeader("Content-Type", "application/json; charset=utf-8")
            res.end(KNodeBuffer.from(body, KNodeBufferEncoding.UTF8))
        }
    }
}
