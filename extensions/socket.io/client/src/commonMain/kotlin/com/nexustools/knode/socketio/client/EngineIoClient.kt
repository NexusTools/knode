package com.nexustools.knode.socketio.client

import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.modules.url.URL
import com.nexustools.knode.socketio.common.EioPacket
import com.nexustools.knode.socketio.common.EioPacketType
import com.nexustools.knode.socketio.common.OpenPayload
import com.nexustools.knode.socketio.common.SioException

/**
 * Engine.IO v4 client managing initial HTTP long-polling or direct WebSocket connection,
 * `2probe`/`3probe`/`5` upgrade from polling to WebSocket, packet buffering across upgrades,
 * and server-driven v4 PING/PONG heartbeats.
 */
class EngineIoClient(
    val url: String,
    val options: SocketIoClientOptions = SocketIoClientOptions()
) : KNodeEventEmitter() {
    enum class State {
        INIT,
        OPENING,
        OPEN,
        CLOSING,
        CLOSED
    }

    val eventLoop: KNodeEventLoop = options.loop ?: KNodeEventLoop.current()

    private val writeBuffer = ArrayDeque<EioPacket>()
    private var transport: EngineIoTransport? = null
    private var probingTransport: EngineIoWebSocketTransport? = null
    private var upgrading = false
    private var pingTimeoutTimer: KNodeTimerHandle? = null

    var state: State = State.INIT
        private set

    var id: String? = null
        private set

    var openPayload: OpenPayload? = null
        private set

    val activeTransportName: String?
        get() = transport?.name

    fun open(): EngineIoClient {
        if (state == State.OPENING || state == State.OPEN) return this
        state = State.OPENING

        val parsed = resolveBaseUrls()
        val transports = filterTransports(options.transports)
        if (transports.isEmpty()) {
            val err = SioException("No supported Engine.IO transports configured", code = "ERR_EIO_NO_TRANSPORTS")
            state = State.CLOSED
            if (listenerCount("error") > 0) emit("error", err)
            emit("close", "no transports", err)
            return this
        }

        val first = transports.first()
        val chosen = createTransport(
            name = first,
            httpBase = parsed.httpUrl,
            wsBase = parsed.wsUrl,
            isSecure = parsed.isSecure,
            queryParams = parsed.query,
            sid = null,
            upgrades = transports
        )
        setTransport(chosen)
        chosen.open()
        return this
    }

    fun sendPacket(packet: EioPacket) {
        if (state != State.OPEN && state != State.OPENING) return
        writeBuffer.addLast(packet)
        flush()
    }

    fun sendMessage(text: String) {
        sendPacket(EioPacket.message(text))
    }

    fun sendBinary(bytes: ByteArray) {
        sendPacket(EioPacket.binaryMessage(bytes))
    }

    fun close() {
        if (state == State.CLOSED || state == State.CLOSING) return
        state = State.CLOSING
        cancelPingTimeout()
        probingTransport?.close()
        probingTransport = null
        upgrading = false
        val t = transport
        if (t != null && state == State.CLOSING) {
            if (t.writable) {
                t.send(listOf(EioPacket.simple(EioPacketType.CLOSE)))
            }
            t.close()
        }
        onTransportClose("forced close")
    }

    fun onOpen(listener: (OpenPayload) -> Unit): KNodeDisposable =
        subscribe("open", KNodeEventListener { args ->
            val p = args.firstOrNull() as? OpenPayload
            if (p != null) listener(p)
        })

    fun onPacket(listener: (EioPacket) -> Unit): KNodeDisposable =
        subscribe("packet", KNodeEventListener { args ->
            val p = args.firstOrNull() as? EioPacket
            if (p != null) listener(p)
        })

    fun onUpgrade(listener: (String) -> Unit): KNodeDisposable =
        subscribe("upgrade", KNodeEventListener { args ->
            val name = args.firstOrNull() as? String
            if (name != null) listener(name)
        })

    fun onClose(listener: (reason: String, cause: Throwable?) -> Unit): KNodeDisposable =
        subscribe("close", KNodeEventListener { args ->
            val reason = args.getOrNull(0) as? String ?: ""
            val cause = args.getOrNull(1) as? Throwable
            listener(reason, cause)
        })

    fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        subscribe("error", KNodeEventListener { args ->
            val err = args.firstOrNull() as? Throwable
            if (err != null) listener(err)
        })

    private fun setTransport(next: EngineIoTransport) {
        transport = next
    }

    private fun createTransport(
        name: String,
        httpBase: String,
        wsBase: String,
        isSecure: Boolean,
        queryParams: Map<String, String>,
        sid: String?,
        upgrades: List<String>
    ): EngineIoTransport {
        val cb = object : EngineIoTransportCallbacks {
            override fun onPacket(packet: EioPacket) {
                handleIncomingPacket(packet, upgrades, httpBase, wsBase, isSecure, queryParams)
            }

            override fun onDrain() {
                emit("drain")
                flush()
            }

            override fun onError(error: Throwable) {
                if (listenerCount("error") > 0) emit("error", error)
            }

            override fun onClose(reason: String, cause: Throwable?) {
                onTransportClose(reason, cause)
            }
        }
        return if (name == "websocket") {
            EngineIoWebSocketTransport(
                baseWsUrl = wsBase,
                sid = sid,
                queryParams = queryParams,
                headers = options.mergedHeaders(),
                tlsOptions = options.tlsOptions,
                handshakeTimeoutMs = options.timeoutMs,
                loop = eventLoop,
                callbacks = cb
            )
        } else {
            EngineIoPollingTransport(
                baseHttpUrl = httpBase,
                isSecure = isSecure,
                queryParams = queryParams,
                headers = options.mergedHeaders(),
                tlsOptions = options.tlsOptions,
                requestTimeoutMs = options.timeoutMs.coerceAtLeast(30_000L),
                loop = eventLoop,
                callbacks = cb
            )
        }
    }

    private fun handleIncomingPacket(
        packet: EioPacket,
        configuredTransports: List<String>,
        httpBase: String,
        wsBase: String,
        isSecure: Boolean,
        queryParams: Map<String, String>
    ) {
        if (state == State.CLOSED) return
        when (packet.type) {
            EioPacketType.OPEN -> {
                val json = packet.textData ?: "{}"
                val handshake = OpenPayload.fromJson(json)
                id = handshake.sid
                openPayload = handshake
                (transport as? EngineIoPollingTransport)?.updateSid(handshake.sid)
                state = State.OPEN
                resetPingTimeout(handshake.pingInterval + handshake.pingTimeout)
                emit("open", handshake)
                flush()

                if (options.upgrade &&
                    transport?.name == "polling" &&
                    configuredTransports.contains("websocket") &&
                    handshake.upgrades.contains("websocket")
                ) {
                    probeWebSocketUpgrade(handshake, wsBase, queryParams)
                }
            }

            EioPacketType.PING -> {
                resetPingTimeout()
                sendPacket(EioPacket.pong(packet.textData))
                emit("heartbeat")
            }

            EioPacketType.CLOSE -> {
                onTransportClose("server close")
            }

            EioPacketType.NOOP -> {
                // Keep-alive / poll-flush noop
            }

            else -> {
                resetPingTimeout()
                emit("packet", packet)
            }
        }
    }

    private fun probeWebSocketUpgrade(
        handshake: OpenPayload,
        wsBase: String,
        queryParams: Map<String, String>
    ) {
        if (state != State.OPEN || upgrading) return
        upgrading = true

        lateinit var probeWs: EngineIoWebSocketTransport
        var probeFailed = false

        val probeCallbacks = object : EngineIoTransportCallbacks {
            var probeHandlerRedirect: EngineIoTransportCallbacks? = null

            override fun onPacket(packet: EioPacket) {
                val redirect = probeHandlerRedirect
                if (redirect != null) {
                    redirect.onPacket(packet)
                    return
                }
                if (probeFailed || state != State.OPEN) return
                if (packet.type == EioPacketType.PONG && packet.textData == "probe") {
                    val oldPolling = transport ?: return
                    oldPolling.pause {
                        if (state != State.OPEN || probeFailed) return@pause
                        upgrading = false
                        probingTransport = null
                        val upgradedCallbacks = object : EngineIoTransportCallbacks {
                            override fun onPacket(packet: EioPacket) {
                                handleIncomingPacket(
                                    packet = packet,
                                    configuredTransports = options.transports,
                                    httpBase = "",
                                    wsBase = wsBase,
                                    isSecure = false,
                                    queryParams = queryParams
                                )
                            }

                            override fun onDrain() {
                                emit("drain")
                                flush()
                            }

                            override fun onError(error: Throwable) {
                                if (listenerCount("error") > 0) emit("error", error)
                            }

                            override fun onClose(reason: String, cause: Throwable?) {
                                onTransportClose(reason, cause)
                            }
                        }
                        probeHandlerRedirect = upgradedCallbacks
                        setTransport(probeWs)
                        probeWs.send(listOf(EioPacket.simple(EioPacketType.UPGRADE)))
                        silentCloseTransport(oldPolling)
                        emit("upgrade", "websocket")
                        flush()
                    }
                }
            }

            override fun onDrain() {
                if (probeFailed) return
                probeHandlerRedirect?.onDrain()
            }

            override fun onError(error: Throwable) {
                if (probeHandlerRedirect != null) {
                    probeHandlerRedirect?.onError(error)
                    return
                }
                abortProbe()
            }

            override fun onClose(reason: String, cause: Throwable?) {
                if (probeHandlerRedirect != null) {
                    probeHandlerRedirect?.onClose(reason, cause)
                    return
                }
                abortProbe()
            }

            private fun abortProbe() {
                if (probeFailed) return
                probeFailed = true
                upgrading = false
                probingTransport = null
            }
        }

        probeWs = EngineIoWebSocketTransport(
            baseWsUrl = wsBase,
            sid = handshake.sid,
            queryParams = queryParams,
            headers = options.mergedHeaders(),
            tlsOptions = options.tlsOptions,
            handshakeTimeoutMs = options.timeoutMs,
            loop = eventLoop,
            callbacks = probeCallbacks,
            onOpenedCallback = {
                if (!probeFailed && state == State.OPEN) {
                    probeWs.send(listOf(EioPacket.ping("probe")))
                }
            }
        )
        probingTransport = probeWs
        probeWs.open()
    }

    private fun silentCloseTransport(t: EngineIoTransport) {
        if (t === transport) return
        // Temporarily clear close propagation if old transport is being retired post-upgrade
        if (t is EngineIoPollingTransport) {
            retiredTransports.add(t)
            t.close()
            retiredTransports.remove(t)
        } else {
            t.close()
        }
    }

    private val retiredTransports = HashSet<EngineIoTransport>()

    private fun flush() {
        val t = transport ?: return
        if (state != State.OPEN || upgrading || !t.writable || writeBuffer.isEmpty()) return
        val toSend = ArrayList<EioPacket>(writeBuffer.size)
        while (writeBuffer.isNotEmpty()) {
            toSend.add(writeBuffer.removeFirst())
        }
        t.send(toSend)
    }

    private fun resetPingTimeout(explicitTimeoutMs: Long? = null) {
        cancelPingTimeout()
        val payload = openPayload
        val ms = explicitTimeoutMs ?: if (payload != null) payload.pingInterval + payload.pingTimeout else 0L
        if (ms <= 0L) return
        pingTimeoutTimer = eventLoop.setTimeout(ms) {
            onTransportClose("ping timeout")
        }
    }

    private fun cancelPingTimeout() {
        pingTimeoutTimer?.cancel()
        pingTimeoutTimer = null
    }

    private fun onTransportClose(reason: String, cause: Throwable? = null) {
        // Ignore close notifications from already-retired polling transport after WS upgrade
        if (retiredTransports.any { it !== transport }) return
        if (state == State.CLOSED) return
        state = State.CLOSED
        cancelPingTimeout()
        writeBuffer.clear()
        val t = transport
        transport = null
        probingTransport?.close()
        probingTransport = null
        if (t != null && t !is EngineIoPollingTransport) {
            t.close()
        }
        emit("close", reason, cause)
    }

    private fun filterTransports(configured: List<String>): List<String> {
        val normalized = configured.map { it.trim().lowercase() }.filter { it == "polling" || it == "websocket" }
        return if (normalized.isEmpty()) listOf("polling", "websocket") else normalized.distinct()
    }

    private data class ResolvedUrls(
        val httpUrl: String,
        val wsUrl: String,
        val isSecure: Boolean,
        val query: Map<String, String>
    )

    private fun resolveBaseUrls(): ResolvedUrls {
        val parsed = URL(url)
        val rawScheme = parsed.protocol.lowercase()
        val isSecure = rawScheme == "https:" || rawScheme == "wss:"
        val httpProto = if (isSecure) "https:" else "http:"
        val wsProto = if (isSecure) "wss:" else "ws:"

        var normalizedPath = options.path.trim()
        if (normalizedPath.isEmpty()) normalizedPath = "/socket.io/"
        if (!normalizedPath.startsWith("/")) normalizedPath = "/$normalizedPath"
        if (!normalizedPath.endsWith("/")) normalizedPath = "$normalizedPath/"

        val mergedQuery = LinkedHashMap<String, String>()
        for ((k, v) in parsed.searchParams.entries()) {
            mergedQuery[k] = v
        }
        for ((k, v) in options.query) {
            mergedQuery[k] = v
        }

        val httpUrl = "$httpProto//${parsed.host}$normalizedPath"
        val wsUrl = "$wsProto//${parsed.host}$normalizedPath"
        return ResolvedUrls(
            httpUrl = httpUrl,
            wsUrl = wsUrl,
            isSecure = isSecure,
            query = mergedQuery
        )
    }
}
