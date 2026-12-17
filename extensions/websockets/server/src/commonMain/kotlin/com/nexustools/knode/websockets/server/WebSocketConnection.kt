package com.nexustools.knode.websockets.server

import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.promise.KNodePromiseResolvers
import com.nexustools.knode.websockets.common.WsCloseCode
import com.nexustools.knode.websockets.common.WsDecodedEvent
import com.nexustools.knode.websockets.common.WsDeflateConfig
import com.nexustools.knode.websockets.common.WsException
import com.nexustools.knode.websockets.common.WsFrameEncoder
import com.nexustools.knode.websockets.common.WsFrameParser
import com.nexustools.knode.websockets.common.WsMessageAssembler
import com.nexustools.knode.websockets.common.WsOpcode
import com.nexustools.knode.websockets.common.WsPerMessageDeflate
import com.nexustools.knode.websockets.common.WsReadyState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Server-side connected RFC 6455 WebSocket session managed by [WebSocketServer].
 */
open class WebSocketConnection internal constructor(
    val id: String,
    val request: WebSocketUpgradeRequest,
    private val socket: KNodeNetSocket,
    val protocol: String?,
    val extensions: String?,
    deflateConfig: WsDeflateConfig?,
    private val options: WebSocketServerOptions,
    val eventLoop: KNodeEventLoop = KNodeEventLoop.current()
) : KNodeEventEmitter() {
    private var state: WsReadyState = WsReadyState.OPEN
    private var closeFrameSent = false
    private var closeFrameReceived = false
    private var closeEventEmitted = false
    private var closedCloseCode = WsCloseCode.ABNORMAL_CLOSURE.code
    private var closedCloseReason = ""
    private var closeResolvers: KNodePromiseResolvers<Unit>? = null
    private var closeTimer: KNodeTimerHandle? = null
    private var pingTimer: KNodeTimerHandle? = null
    private var pingTimeoutTimer: KNodeTimerHandle? = null
    private var queuedWriteBytes: Long = 0L
    private var drainWaiting = false

    private val deflate: WsPerMessageDeflate? =
        if (deflateConfig != null && deflateConfig.enabled) WsPerMessageDeflate(deflateConfig, isServer = true) else null
    private val frameParser = WsFrameParser(
        expectMasked = true,
        maxPayloadBytes = options.maxPayloadBytes,
        allowRsv1 = deflate != null
    )
    private val assembler = WsMessageAssembler(
        maxMessageBytes = options.maxPayloadBytes,
        deflate = deflate,
        validateUtf8 = true
    )

    private val dataSub: KNodeDisposable
    private val endSub: KNodeDisposable
    private val errSub: KNodeDisposable
    private val closeSub: KNodeDisposable
    private val drainSub: KNodeDisposable

    init {
        socket.setNoDelay(true)
        dataSub = socket.onData { buf -> onWireData(buf.toByteArray()) }
        endSub = socket.onEnd { onSocketEnded() }
        errSub = socket.onError { err ->
            if (state != WsReadyState.CLOSED && listenerCount("error") > 0) {
                emit("error", err)
            }
            onSocketEnded()
        }
        closeSub = socket.onClose { onSocketEnded() }
        drainSub = socket.onDrain {
            if (drainWaiting && queuedWriteBytes <= DEFAULT_HIGH_WATER_MARK) {
                drainWaiting = false
                emit("drain")
            }
        }
        startKeepaliveTimers()
    }

    internal fun feedInitialBytes(head: ByteArray) {
        if (head.isNotEmpty() && state != WsReadyState.CLOSED) {
            onWireData(head)
        }
    }

    val readyState: WsReadyState
        get() = state

    val isOpen: Boolean
        get() = state == WsReadyState.OPEN

    val remoteAddress: String?
        get() = request.remoteAddress

    val remotePort: Int?
        get() = request.remotePort

    val bufferedAmount: Long
        get() = queuedWriteBytes.coerceAtLeast(0L)

    fun send(text: String): KNodePromise<Unit> =
        sendData(WsOpcode.TEXT, text.encodeToByteArray())

    fun send(bytes: ByteArray): KNodePromise<Unit> =
        sendData(WsOpcode.BINARY, bytes)

    fun send(buffer: KNodeBuffer, isBinary: Boolean = true): KNodePromise<Unit> =
        if (isBinary) send(buffer.toByteArray()) else send(buffer.toString(KNodeBufferEncoding.UTF8))

    suspend fun sendAwait(text: String) {
        awaitPromise(send(text))
    }

    suspend fun sendAwait(bytes: ByteArray) {
        awaitPromise(send(bytes))
    }

    suspend fun sendAwait(buffer: KNodeBuffer, isBinary: Boolean = true) {
        awaitPromise(send(buffer, isBinary))
    }

    fun ping(data: ByteArray = ByteArray(0)): KNodePromise<Unit> {
        if (state != WsReadyState.OPEN) {
            return KNodePromise.reject(
                WsException("Cannot send PING when connection state is $state", code = "ERR_WS_NOT_OPEN"),
                eventLoop
            )
        }
        return writeWireChunks(listOf(WsFrameEncoder.encodePing(payload = data, masked = false)))
    }

    fun ping(buffer: KNodeBuffer): KNodePromise<Unit> = ping(buffer.toByteArray())

    fun pong(data: ByteArray = ByteArray(0)): KNodePromise<Unit> {
        if (state != WsReadyState.OPEN && state != WsReadyState.CLOSING) {
            return KNodePromise.reject(
                WsException("Cannot send PONG when connection state is $state", code = "ERR_WS_NOT_OPEN"),
                eventLoop
            )
        }
        return writeWireChunks(listOf(WsFrameEncoder.encodePong(payload = data, masked = false)))
    }

    fun pong(buffer: KNodeBuffer): KNodePromise<Unit> = pong(buffer.toByteArray())

    fun close(
        code: Int = WsCloseCode.NORMAL_CLOSURE.code,
        reason: String = ""
    ): KNodePromise<Unit> {
        if (state == WsReadyState.CLOSED) {
            return KNodePromise.resolve(Unit, eventLoop)
        }
        val existing = closeResolvers
        if (existing != null) return existing.promise

        val resolvers = KNodePromise.withResolvers<Unit>(eventLoop)
        closeResolvers = resolvers
        state = WsReadyState.CLOSING
        stopKeepaliveTimers()
        sendCloseFrame(code, reason)
        startCloseTimer(code, reason)
        return resolvers.promise
    }

    suspend fun closeAwait(
        code: Int = WsCloseCode.NORMAL_CLOSURE.code,
        reason: String = ""
    ) {
        awaitPromise(close(code, reason))
    }

    fun terminate() {
        cancelCloseTimer()
        stopKeepaliveTimers()
        detachSocketHandlers()
        deflate?.close()
        state = WsReadyState.CLOSED
        socket.destroy()
        emitClosedOnce(
            code = if (closeFrameReceived) closedCloseCode else WsCloseCode.ABNORMAL_CLOSURE.code,
            reason = if (closeFrameReceived) closedCloseReason else "",
            wasClean = closeFrameSent && closeFrameReceived
        )
        closeResolvers?.resolve(Unit)
    }

    fun onMessage(listener: (WebSocketServerMessage) -> Unit): KNodeDisposable =
        subscribe("message", KNodeEventListener { args ->
            val msg = args.getOrNull(0) as? WebSocketServerMessage
            if (msg != null) listener(msg)
        })

    fun onText(listener: (String) -> Unit): KNodeDisposable =
        subscribe("message", KNodeEventListener { args ->
            val msg = args.getOrNull(0) as? WebSocketServerMessage
            if (msg != null && !msg.isBinary) listener(msg.asText())
        })

    fun onBinary(listener: (ByteArray) -> Unit): KNodeDisposable =
        subscribe("message", KNodeEventListener { args ->
            val msg = args.getOrNull(0) as? WebSocketServerMessage
            if (msg != null && msg.isBinary) listener(msg.asByteArray())
        })

    fun onPing(listener: (KNodeBuffer) -> Unit): KNodeDisposable =
        subscribe("ping", KNodeEventListener { args ->
            val buf = args.getOrNull(0) as? KNodeBuffer
            if (buf != null) listener(buf)
        })

    fun onPong(listener: (KNodeBuffer) -> Unit): KNodeDisposable =
        subscribe("pong", KNodeEventListener { args ->
            val buf = args.getOrNull(0) as? KNodeBuffer
            if (buf != null) listener(buf)
        })

    fun onClose(listener: (code: Int, reason: String, wasClean: Boolean) -> Unit): KNodeDisposable =
        subscribe("close", KNodeEventListener { args ->
            val code = (args.getOrNull(0) as? Int) ?: closedCloseCode
            val reason = (args.getOrNull(1) as? String) ?: closedCloseReason
            val clean = (args.getOrNull(2) as? Boolean) ?: false
            listener(code, reason, clean)
        })

    fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        subscribe("error", KNodeEventListener { args ->
            val err = args.getOrNull(0) as? Throwable
            if (err != null) listener(err)
        })

    fun onDrain(listener: () -> Unit): KNodeDisposable =
        subscribe("drain", KNodeEventListener { listener() })

    private fun sendData(opcode: WsOpcode, rawPayload: ByteArray): KNodePromise<Unit> {
        if (state != WsReadyState.OPEN) {
            return KNodePromise.reject(
                WsException("Cannot send data when connection state is $state", code = "ERR_WS_NOT_OPEN"),
                eventLoop
            )
        }
        val defl = deflate
        val payload: ByteArray
        val rsv1: Boolean
        if (defl != null && defl.shouldCompress(rawPayload.size)) {
            payload = defl.compress(rawPayload)
            rsv1 = true
        } else {
            payload = rawPayload
            rsv1 = false
        }
        val chunks = WsFrameEncoder.encodeFragmented(
            opcode = opcode,
            payload = payload,
            maxFragmentSize = options.fragmentThresholdBytes,
            masked = false,
            rsv1OnFirst = rsv1
        )
        return writeWireChunks(chunks)
    }

    private fun writeWireChunks(chunks: List<ByteArray>): KNodePromise<Unit> {
        var totalSize = 0L
        for (c in chunks) totalSize += c.size.toLong()
        queuedWriteBytes += totalSize
        if (queuedWriteBytes > DEFAULT_HIGH_WATER_MARK) {
            drainWaiting = true
        }
        for (c in chunks) {
            val ok = socket.write(KNodeBuffer.wrap(c))
            if (!ok) {
                drainWaiting = true
            }
        }
        return socket.flush().then(
            onFulfilled = {
                queuedWriteBytes = (queuedWriteBytes - totalSize).coerceAtLeast(0L)
                if (drainWaiting && queuedWriteBytes <= DEFAULT_HIGH_WATER_MARK) {
                    drainWaiting = false
                    emit("drain")
                }
            },
            onRejected = { err ->
                queuedWriteBytes = (queuedWriteBytes - totalSize).coerceAtLeast(0L)
                throw err
            }
        )
    }

    private fun onWireData(chunk: ByteArray) {
        if (state == WsReadyState.CLOSED) return
        val events = try {
            val frames = frameParser.feed(chunk)
            assembler.feed(frames)
        } catch (ex: WsException) {
            handleProtocolFailure(ex)
            return
        } catch (t: Throwable) {
            handleProtocolFailure(
                WsException(
                    message = t.message ?: "WebSocket server frame decode failure",
                    closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                    code = "ERR_WS_FRAME_ERROR",
                    cause = t
                )
            )
            return
        }

        for (event in events) {
            if (state == WsReadyState.CLOSED) break
            when (event) {
                is WsDecodedEvent.Text -> emit("message", WebSocketServerMessage.text(event.text))
                is WsDecodedEvent.Binary -> emit("message", WebSocketServerMessage.binary(event.bytes))
                is WsDecodedEvent.Ping -> {
                    emit("ping", KNodeBuffer.wrap(event.payload))
                    if (options.autoPong && state == WsReadyState.OPEN) {
                        pong(event.payload)
                    }
                }
                is WsDecodedEvent.Pong -> {
                    cancelPingTimeoutTimer()
                    emit("pong", KNodeBuffer.wrap(event.payload))
                }
                is WsDecodedEvent.Close -> {
                    handleRemoteClose(event.code, event.reason)
                }
            }
        }
    }

    private fun handleRemoteClose(code: Int, reason: String) {
        closeFrameReceived = true
        closedCloseCode = code
        closedCloseReason = reason
        cancelCloseTimer()
        stopKeepaliveTimers()

        if (!closeFrameSent) {
            state = WsReadyState.CLOSING
            val replyCode = if (WsCloseCode.isValidWireCode(code)) code else WsCloseCode.NORMAL_CLOSURE.code
            sendCloseFrame(replyCode, reason)
        }

        state = WsReadyState.CLOSED
        detachSocketHandlers()
        deflate?.close()
        socket.flush().finallyDo {
            socket.destroy()
        }
        emitClosedOnce(code, reason, wasClean = true)
        closeResolvers?.resolve(Unit)
    }

    private fun handleProtocolFailure(ex: WsException) {
        stopKeepaliveTimers()
        cancelCloseTimer()
        if (state == WsReadyState.OPEN) {
            state = WsReadyState.CLOSING
            val wireCode = ex.closeCode?.takeIf { WsCloseCode.isValidWireCode(it) }
                ?: WsCloseCode.PROTOCOL_ERROR.code
            sendCloseFrame(wireCode, ex.message.take(100))
        }
        if (listenerCount("error") > 0) {
            emit("error", ex)
        }
        state = WsReadyState.CLOSED
        detachSocketHandlers()
        deflate?.close()
        socket.flush().finallyDo {
            socket.destroy()
        }
        emitClosedOnce(
            code = ex.closeCode ?: WsCloseCode.PROTOCOL_ERROR.code,
            reason = ex.message,
            wasClean = false
        )
        closeResolvers?.resolve(Unit)
    }

    private fun sendCloseFrame(code: Int, reason: String) {
        if (closeFrameSent) return
        closeFrameSent = true
        val safeCode = if (code == WsCloseCode.NO_STATUS_RECEIVED.code) null
        else if (WsCloseCode.isValidSendCode(code)) code
        else WsCloseCode.NORMAL_CLOSURE.code
        val bytes = if (safeCode == null) {
            WsFrameEncoder.encodeClose(code = null, reason = "", masked = false)
        } else {
            WsFrameEncoder.encodeClose(code = safeCode, reason = truncateUtf8(reason, 123), masked = false)
        }
        socket.write(KNodeBuffer.wrap(bytes))
    }

    private fun onSocketEnded() {
        if (state == WsReadyState.CLOSED) return
        cancelCloseTimer()
        stopKeepaliveTimers()
        detachSocketHandlers()
        deflate?.close()
        state = WsReadyState.CLOSED
        val wasClean = closeFrameSent && closeFrameReceived
        val code = if (closeFrameReceived) closedCloseCode else WsCloseCode.ABNORMAL_CLOSURE.code
        val reason = if (closeFrameReceived) closedCloseReason else ""
        emitClosedOnce(code, reason, wasClean = wasClean)
        closeResolvers?.resolve(Unit)
    }

    private fun emitClosedOnce(code: Int, reason: String, wasClean: Boolean) {
        if (closeEventEmitted) return
        closeEventEmitted = true
        closedCloseCode = code
        closedCloseReason = reason
        emit("close", code, reason, wasClean)
    }

    private fun detachSocketHandlers() {
        dataSub.dispose()
        endSub.dispose()
        errSub.dispose()
        closeSub.dispose()
        drainSub.dispose()
    }

    private fun startCloseTimer(code: Int, reason: String) {
        cancelCloseTimer()
        val ms = options.closeTimeoutMs
        if (ms <= 0L) return
        closeTimer = eventLoop.setTimeout(ms) {
            if (state != WsReadyState.CLOSED) {
                state = WsReadyState.CLOSED
                detachSocketHandlers()
                deflate?.close()
                socket.destroy()
                emitClosedOnce(code, reason, wasClean = false)
                closeResolvers?.resolve(Unit)
            }
        }
    }

    private fun cancelCloseTimer() {
        closeTimer?.cancel()
        closeTimer = null
    }

    private fun startKeepaliveTimers() {
        stopKeepaliveTimers()
        val intervalMs = options.pingIntervalMs
        if (intervalMs <= 0L) return
        pingTimer = eventLoop.setInterval(intervalMs) {
            if (state != WsReadyState.OPEN) {
                stopKeepaliveTimers()
                return@setInterval
            }
            ping(ByteArray(0))
            if (options.pingTimeoutMs > 0L && pingTimeoutTimer == null) {
                pingTimeoutTimer = eventLoop.setTimeout(options.pingTimeoutMs) {
                    pingTimeoutTimer = null
                    if (state == WsReadyState.OPEN) {
                        val err = WsException(
                            message = "Server WebSocket client ping timeout after ${options.pingTimeoutMs}ms",
                            closeCode = WsCloseCode.ABNORMAL_CLOSURE.code,
                            code = "ERR_WS_PING_TIMEOUT"
                        )
                        if (listenerCount("error") > 0) emit("error", err)
                        terminate()
                    }
                }
            }
        }
    }

    private fun cancelPingTimeoutTimer() {
        pingTimeoutTimer?.cancel()
        pingTimeoutTimer = null
    }

    private fun stopKeepaliveTimers() {
        pingTimer?.cancel()
        pingTimer = null
        cancelPingTimeoutTimer()
    }

    private suspend fun <T> awaitPromise(promise: KNodePromise<T>): T {
        if (eventLoop.isRunning) {
            return promise.await()
        }
        val settledSignal = CompletableDeferred<Unit>()
        var resultValue: T? = null
        var resultError: Throwable? = null
        promise.then(
            onFulfilled = { v ->
                resultValue = v
                settledSignal.complete(Unit)
            },
            onRejected = { err ->
                resultError = err
                settledSignal.complete(Unit)
            }
        )
        while (!settledSignal.isCompleted) {
            if (!eventLoop.runOnce()) {
                val nextDelayMs = eventLoop.nextTimerDelayMs()
                if (nextDelayMs == null && eventLoop.isAutoPumpEnabled) {
                    settledSignal.await()
                } else {
                    val waitMs = nextDelayMs?.coerceIn(1L, 50L) ?: 50L
                    withTimeoutOrNull(waitMs) {
                        settledSignal.await()
                    }
                }
            }
        }
        resultError?.let { throw it }
        @Suppress("UNCHECKED_CAST")
        return resultValue as T
    }

    private fun truncateUtf8(text: String, maxBytes: Int): String {
        val raw = text.encodeToByteArray()
        if (raw.size <= maxBytes) return text
        var end = maxBytes
        while (end > 0 && (raw[end].toInt() and 0xC0) == 0x80) {
            end--
        }
        return raw.copyOfRange(0, end).decodeToString()
    }

    companion object {
        private const val DEFAULT_HIGH_WATER_MARK = 65_536L
    }
}
