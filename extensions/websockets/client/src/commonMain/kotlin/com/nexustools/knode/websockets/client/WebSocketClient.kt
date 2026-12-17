package com.nexustools.knode.websockets.client

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.promise.KNodePromiseResolvers
import com.nexustools.knode.websockets.common.WsCloseCode
import com.nexustools.knode.websockets.common.WsException
import com.nexustools.knode.websockets.common.WsReadyState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Multiplatform RFC 6455 WebSocket client built on `:modules:net`, `:modules:tls`, `:modules:http`,
 * and `:modules:https`, automatically delegating to browser `window.WebSocket` when running on browser targets.
 */
open class WebSocketClient(
    val options: WebSocketClientOptions
) : KNodeEventEmitter() {
    constructor(
        url: String,
        protocols: List<String> = emptyList(),
        options: WebSocketClientOptions = WebSocketClientOptions()
    ) : this(
        options.copy(
            url = url,
            protocols = if (protocols.isNotEmpty()) protocols else options.protocols
        )
    )

    val url: String = options.url
    val eventLoop: KNodeEventLoop = options.loop ?: KNodeEventLoop.current()

    private var state: WsReadyState = WsReadyState.CONNECTING
    private var connectStarted = false
    private var transport: WebSocketTransport? = null
    private var connectResolvers: KNodePromiseResolvers<Unit>? = null
    private var closeResolvers: KNodePromiseResolvers<Unit>? = null
    private var lastCloseCode: Int = WsCloseCode.ABNORMAL_CLOSURE.code
    private var lastCloseReason: String = ""
    private var lastWasClean: Boolean = false

    val readyState: WsReadyState
        get() = state

    val isOpen: Boolean
        get() = state == WsReadyState.OPEN

    val protocol: String?
        get() = transport?.protocol

    val extensions: String?
        get() = transport?.extensions

    val bufferedAmount: Long
        get() = transport?.bufferedAmount ?: 0L

    val responseHeaders: Map<String, String>
        get() = transport?.responseHeaders ?: emptyMap()

    val handshakeStatusCode: Int
        get() = transport?.statusCode ?: 0

    fun connect(): KNodePromise<Unit> {
        if (url.isBlank()) {
            return KNodePromise.reject(
                WsException("WebSocket URL cannot be blank", code = "ERR_WS_INVALID_URL"),
                eventLoop
            )
        }
        val existingConnect = connectResolvers
        if (connectStarted && existingConnect != null) {
            return existingConnect.promise
        }
        if (state == WsReadyState.OPEN) {
            return KNodePromise.resolve(Unit, eventLoop)
        }

        connectStarted = true
        state = WsReadyState.CONNECTING
        val resolvers = KNodePromise.withResolvers<Unit>(eventLoop)
        connectResolvers = resolvers

        val callbacks = object : WebSocketTransportCallbacks {
            override fun onOpen(protocol: String?, statusCode: Int, responseHeaders: Map<String, String>) {
                state = WsReadyState.OPEN
                if (listenerCount("upgrade") > 0) {
                    emit("upgrade", statusCode, responseHeaders)
                }
                emit("open")
                resolvers.resolve(Unit)
            }

            override fun onText(text: String) {
                emit("message", WebSocketMessage.text(text))
            }

            override fun onBinary(bytes: ByteArray) {
                emit("message", WebSocketMessage.binary(bytes))
            }

            override fun onPing(payload: ByteArray) {
                emit("ping", KNodeBuffer.wrap(payload))
            }

            override fun onPong(payload: ByteArray) {
                emit("pong", KNodeBuffer.wrap(payload))
            }

            override fun onClose(code: Int, reason: String, wasClean: Boolean) {
                val previous = state
                state = WsReadyState.CLOSED
                lastCloseCode = code
                lastCloseReason = reason
                lastWasClean = wasClean
                if (previous == WsReadyState.CONNECTING) {
                    resolvers.reject(
                        WsException(
                            message = "WebSocket closed during connection ($code): $reason",
                            closeCode = code,
                            code = "ERR_WS_CONNECT_CLOSED"
                        )
                    )
                }
                closeResolvers?.resolve(Unit)
                emit("close", code, reason, wasClean)
            }

            override fun onError(error: Throwable) {
                if (state == WsReadyState.CONNECTING) {
                    resolvers.reject(error)
                }
                if (listenerCount("error") > 0) {
                    emit("error", error)
                }
            }

            override fun onDrain() {
                emit("drain")
            }
        }

        val selectedTransport: WebSocketTransport = if (WebSocketBrowserBridge.shouldUseBrowserWebSocket()) {
            WebSocketBrowserTransport(url, options, eventLoop, callbacks)
        } else {
            WebSocketSocketTransport(url, options, eventLoop, callbacks)
        }
        transport = selectedTransport
        selectedTransport.connect()
        return resolvers.promise
    }

    suspend fun connectAwait() {
        awaitPromise(connect())
    }

    fun send(text: String): KNodePromise<Unit> {
        val t = transport ?: return KNodePromise.reject(
            WsException("WebSocket is not open", code = "ERR_WS_NOT_OPEN"),
            eventLoop
        )
        return t.sendText(text)
    }

    fun send(bytes: ByteArray): KNodePromise<Unit> {
        val t = transport ?: return KNodePromise.reject(
            WsException("WebSocket is not open", code = "ERR_WS_NOT_OPEN"),
            eventLoop
        )
        return t.sendBinary(bytes)
    }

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
        val t = transport ?: return KNodePromise.reject(
            WsException("WebSocket is not open", code = "ERR_WS_NOT_OPEN"),
            eventLoop
        )
        return t.ping(data)
    }

    fun ping(buffer: KNodeBuffer): KNodePromise<Unit> = ping(buffer.toByteArray())

    fun pong(data: ByteArray = ByteArray(0)): KNodePromise<Unit> {
        val t = transport ?: return KNodePromise.reject(
            WsException("WebSocket is not open", code = "ERR_WS_NOT_OPEN"),
            eventLoop
        )
        return t.pong(data)
    }

    fun pong(buffer: KNodeBuffer): KNodePromise<Unit> = pong(buffer.toByteArray())

    fun close(
        code: Int = WsCloseCode.NORMAL_CLOSURE.code,
        reason: String = ""
    ): KNodePromise<Unit> {
        if (state == WsReadyState.CLOSED) {
            return KNodePromise.resolve(Unit, eventLoop)
        }
        val existingClose = closeResolvers
        if (existingClose != null) {
            return existingClose.promise
        }
        val resolvers = KNodePromise.withResolvers<Unit>(eventLoop)
        closeResolvers = resolvers
        state = WsReadyState.CLOSING
        val t = transport
        if (t == null) {
            state = WsReadyState.CLOSED
            resolvers.resolve(Unit)
            emit("close", WsCloseCode.NORMAL_CLOSURE.code, reason, false)
            return resolvers.promise
        }
        return t.close(code, reason).thenCompose(
            onFulfilled = { resolvers.promise },
            onRejected = { err -> KNodePromise.reject(err, eventLoop) }
        )
    }

    suspend fun closeAwait(
        code: Int = WsCloseCode.NORMAL_CLOSURE.code,
        reason: String = ""
    ) {
        awaitPromise(close(code, reason))
    }

    fun terminate() {
        transport?.terminate()
        state = WsReadyState.CLOSED
    }

    fun onOpen(listener: () -> Unit): KNodeDisposable =
        subscribe("open", KNodeEventListener { listener() })

    fun onMessage(listener: (WebSocketMessage) -> Unit): KNodeDisposable =
        subscribe("message", KNodeEventListener { args ->
            val msg = args.getOrNull(0) as? WebSocketMessage
            if (msg != null) listener(msg)
        })

    fun onText(listener: (String) -> Unit): KNodeDisposable =
        subscribe("message", KNodeEventListener { args ->
            val msg = args.getOrNull(0) as? WebSocketMessage
            if (msg != null && !msg.isBinary) listener(msg.asText())
        })

    fun onBinary(listener: (ByteArray) -> Unit): KNodeDisposable =
        subscribe("message", KNodeEventListener { args ->
            val msg = args.getOrNull(0) as? WebSocketMessage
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
            val code = (args.getOrNull(0) as? Int) ?: lastCloseCode
            val reason = (args.getOrNull(1) as? String) ?: lastCloseReason
            val clean = (args.getOrNull(2) as? Boolean) ?: lastWasClean
            listener(code, reason, clean)
        })

    fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        subscribe("error", KNodeEventListener { args ->
            val err = args.getOrNull(0) as? Throwable
            if (err != null) listener(err)
        })

    fun onDrain(listener: () -> Unit): KNodeDisposable =
        subscribe("drain", KNodeEventListener { listener() })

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

    companion object {
        fun connect(
            url: String,
            options: WebSocketClientOptions = WebSocketClientOptions()
        ): WebSocketClient = WebSocketClient(url, options = options).also { it.connect() }
    }
}
