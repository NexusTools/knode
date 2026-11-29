package com.nexustools.knode.socketio.client

import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.socketio.common.EioPacket
import com.nexustools.knode.socketio.common.SioDecoder
import com.nexustools.knode.socketio.common.SioEncodedPacket
import com.nexustools.knode.socketio.common.SioException
import com.nexustools.knode.socketio.common.SioParser
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.random.Random

/**
 * Shared Engine.IO connection and Socket.IO namespace multiplexer handling reconnection
 * with exponential backoff and randomized jitter.
 */
class SocketIoManager(
    val url: String,
    val options: SocketIoClientOptions = SocketIoClientOptions()
) : KNodeEventEmitter() {
    val eventLoop: KNodeEventLoop = options.loop ?: KNodeEventLoop.current()

    private val namespaces = LinkedHashMap<String, SocketIoClientSocket>()
    private val activeNamespaces = LinkedHashSet<String>()
    private val decoder = SioDecoder()

    private var engine: EngineIoClient? = null
    private var skipReconnect = false
    private var reconnecting = false
    private var reconnectAttempt = 0
    private var reconnectTimer: KNodeTimerHandle? = null
    private var connectTimeoutTimer: KNodeTimerHandle? = null

    val engineSocketId: String?
        get() = engine?.id

    val activeTransportName: String?
        get() = engine?.activeTransportName

    var isClosed: Boolean = false
        private set

    fun socket(
        namespace: String = "/",
        auth: Map<String, Any?> = options.auth
    ): SocketIoClientSocket {
        val normalized = SioParser.normalizeNamespace(namespace)
        return namespaces.getOrPut(normalized) {
            SocketIoClientSocket(this, normalized, auth)
        }.also { sock ->
            if (auth.isNotEmpty() && sock.auth !== auth) {
                sock.auth = auth
            }
        }
    }

    fun isEngineOpen(): Boolean =
        engine?.state == EngineIoClient.State.OPEN

    fun isEngineWritable(): Boolean =
        isEngineOpen()

    fun openIfNeeded() {
        isClosed = false
        val current = engine
        if (current != null &&
            (current.state == EngineIoClient.State.OPEN || current.state == EngineIoClient.State.OPENING)
        ) {
            return
        }
        skipReconnect = false
        cancelReconnectTimer()
        decoder.reset()

        val eio = EngineIoClient(url, options)
        engine = eio

        startConnectTimeout(eio)

        eio.onOpen {
            cancelConnectTimeout()
            val wasReconnect = reconnecting
            val attemptsDone = reconnectAttempt
            reconnecting = false
            reconnectAttempt = 0
            emit("open")
            if (wasReconnect) {
                emit("reconnect", attemptsDone)
            }
            for (ns in activeNamespaces.toList()) {
                namespaces[ns]?.onEngineOpen()
            }
        }

        eio.onUpgrade { name ->
            emit("upgrade", name)
        }

        eio.onPacket { pkt ->
            val decoded = try {
                decoder.addEnginePacket(pkt)
            } catch (err: Throwable) {
                if (listenerCount("error") > 0) emit("error", err)
                return@onPacket
            }
            if (decoded != null) {
                val targetNs = SioParser.normalizeNamespace(decoded.namespace)
                namespaces[targetNs]?.handlePacket(decoded)
            }
        }

        eio.onError { err ->
            cancelConnectTimeout()
            if (listenerCount("error") > 0) {
                emit("error", err)
            }
            for (ns in activeNamespaces.toList()) {
                namespaces[ns]?.notifyConnectError(err)
            }
            if (reconnecting) {
                emit("reconnect_error", err)
            }
        }

        eio.onClose { reason, cause ->
            cancelConnectTimeout()
            decoder.reset()
            for (ns in activeNamespaces.toList()) {
                val mappedReason = when {
                    skipReconnect -> "io client disconnect"
                    reason == "ping timeout" -> "ping timeout"
                    else -> "transport close"
                }
                namespaces[ns]?.onNamespaceDisconnected(mappedReason, cause)
            }
            emit("close", reason, cause)
            if (!skipReconnect && options.reconnection && activeNamespaces.isNotEmpty()) {
                scheduleReconnect()
            }
        }

        eio.open()
    }

    fun close() {
        isClosed = true
        skipReconnect = true
        reconnecting = false
        reconnectAttempt = 0
        cancelReconnectTimer()
        cancelConnectTimeout()
        val activeEngine = engine
        engine = null
        activeEngine?.close()
    }

    internal fun activateSocket(socket: SocketIoClientSocket) {
        namespaces[socket.namespace] = socket
        activeNamespaces.add(socket.namespace)
    }

    internal fun deactivateSocket(socket: SocketIoClientSocket) {
        activeNamespaces.remove(socket.namespace)
        if (activeNamespaces.isEmpty()) {
            close()
        }
    }

    internal fun sendSioPacket(encoded: SioEncodedPacket) {
        val eio = engine ?: return
        eio.sendMessage(encoded.textFrame)
        for (bin in encoded.binaryAttachments) {
            eio.sendBinary(bin)
        }
    }

    fun computeReconnectDelayMs(attempt: Int): Long {
        val exp = options.reconnectionDelayMs.toDouble() * 2.0.pow((attempt - 1).coerceAtLeast(0))
        val capped = min(exp, options.reconnectionDelayMaxMs.toDouble())
        val jitterFactor = options.randomizationFactor
        if (jitterFactor <= 0.0) {
            return capped.roundToLong().coerceAtLeast(0L)
        }
        val sign = if (Random.nextBoolean()) 1.0 else -1.0
        val rand = Random.nextDouble() * jitterFactor * capped * sign
        val finalDelay = min(capped + rand, options.reconnectionDelayMaxMs.toDouble())
        return finalDelay.roundToLong().coerceAtLeast(0L)
    }

    fun onReconnectAttempt(listener: (Int) -> Unit): KNodeDisposable =
        subscribe("reconnect_attempt", KNodeEventListener { args ->
            val n = args.firstOrNull() as? Int ?: return@KNodeEventListener
            listener(n)
        })

    fun onReconnect(listener: (Int) -> Unit): KNodeDisposable =
        subscribe("reconnect", KNodeEventListener { args ->
            val n = args.firstOrNull() as? Int ?: return@KNodeEventListener
            listener(n)
        })

    fun onReconnectFailed(listener: () -> Unit): KNodeDisposable =
        subscribe("reconnect_failed", KNodeEventListener { listener() })

    fun onUpgrade(listener: (String) -> Unit): KNodeDisposable =
        subscribe("upgrade", KNodeEventListener { args ->
            val t = args.firstOrNull() as? String ?: return@KNodeEventListener
            listener(t)
        })

    private fun scheduleReconnect() {
        if (skipReconnect || reconnectTimer != null) return
        if (reconnectAttempt >= options.reconnectionAttempts) {
            reconnecting = false
            emit("reconnect_failed")
            return
        }
        reconnecting = true
        reconnectAttempt++
        val delayMs = computeReconnectDelayMs(reconnectAttempt)
        emit("reconnect_attempt", reconnectAttempt)
        reconnectTimer = eventLoop.setTimeout(delayMs) {
            reconnectTimer = null
            if (!skipReconnect && activeNamespaces.isNotEmpty()) {
                openIfNeeded()
            }
        }
    }

    private fun startConnectTimeout(eio: EngineIoClient) {
        cancelConnectTimeout()
        val ms = options.timeoutMs
        if (ms <= 0L) return
        connectTimeoutTimer = eventLoop.setTimeout(ms) {
            connectTimeoutTimer = null
            if (engine === eio && eio.state != EngineIoClient.State.OPEN) {
                val timeoutErr = SioException(
                    message = "Engine.IO connection timed out after ${ms}ms",
                    code = "ERR_SOCKETIO_TIMEOUT"
                )
                for (ns in activeNamespaces.toList()) {
                    namespaces[ns]?.notifyConnectError(timeoutErr)
                }
                eio.close()
            }
        }
    }

    private fun cancelReconnectTimer() {
        reconnectTimer?.cancel()
        reconnectTimer = null
    }

    private fun cancelConnectTimeout() {
        connectTimeoutTimer?.cancel()
        connectTimeoutTimer = null
    }
}
