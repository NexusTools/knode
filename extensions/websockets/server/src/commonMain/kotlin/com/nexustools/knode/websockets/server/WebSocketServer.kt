package com.nexustools.knode.websockets.server

import com.nexustools.knode.api.KNodeHttpServer
import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.promise.KNodePromiseResolvers
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.websockets.common.WsCloseCode
import com.nexustools.knode.websockets.common.WsException
import com.nexustools.knode.websockets.common.WsHandshakeValidator
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * RFC 6455 WebSocket server supporting standalone TCP/TLS listening, `httpServer` upgrade
 * attachment via [WsHttpServer], or `noServer = true` with manual [handleUpgrade].
 */
open class WebSocketServer(
    val options: WebSocketServerOptions = WebSocketServerOptions()
) : KNodeEventEmitter() {
    val eventLoop: KNodeEventLoop = options.loop ?: KNodeEventLoop.current()

    private val lock = KNodePlatformLock()
    private val trackedClients = LinkedHashSet<WebSocketConnection>()
    private var ownedHttpServer: WsHttpServer? = null
    private var attachedUpgradeSub: KNodeDisposable? = null
    private var closedFlag = false
    private var listeningPortPromise: KNodePromiseResolvers<Int>? = null

    init {
        val externalServer = options.httpServer
        if (externalServer != null) {
            if (externalServer !is WsUpgradeEmitter) {
                throw WsException(
                    message = "Attached KNodeHttpServer does not implement WsUpgradeEmitter; create it with WsHttpServer.create(...) or use noServer = true with handleUpgrade(...)",
                    code = "ERR_WS_UPGRADE_UNSUPPORTED"
                )
            }
            attachedUpgradeSub = externalServer.onUpgrade { req, sock, head ->
                if (!matchesPath(req.pathname)) {
                    rejectHttpUpgrade(sock, 404, "WebSocket path not found")
                    return@onUpgrade
                }
                handleUpgrade(req, sock, head)
            }
        } else if (!options.noServer) {
            val created = if (options.tlsOptions != null) {
                WsHttpServer.createTls(options.tlsOptions) { _, res ->
                    res.statusCode = 426
                    res.setHeader("Upgrade", "websocket")
                    res.setHeader("Content-Type", "text/plain")
                    res.end(KNodeBuffer.from("Upgrade Required", KNodeBufferEncoding.UTF8))
                }
            } else {
                WsHttpServer.create { _, res ->
                    res.statusCode = 426
                    res.setHeader("Upgrade", "websocket")
                    res.setHeader("Content-Type", "text/plain")
                    res.end(KNodeBuffer.from("Upgrade Required", KNodeBufferEncoding.UTF8))
                }
            }
            created.onUpgrade { req, sock, head ->
                if (!matchesPath(req.pathname)) {
                    rejectHttpUpgrade(sock, 404, "WebSocket path not found")
                    return@onUpgrade
                }
                handleUpgrade(req, sock, head)
            }
            created.onError { err ->
                if (listenerCount("error") > 0) emit("error", err)
            }
            created.onClose {
                emit("close")
            }
            ownedHttpServer = created
        }
    }

    val clients: Set<WebSocketConnection>
        get() = lock.withLock { trackedClients.toSet() }

    val listening: Boolean
        get() = (ownedHttpServer ?: options.httpServer)?.listening ?: false

    val httpServer: KNodeHttpServer?
        get() = ownedHttpServer ?: options.httpServer

    fun address(): KNodeSocketAddress? = httpServer?.address()

    fun listen(
        port: Int = options.port,
        host: String = options.host,
        callback: (() -> Unit)? = null
    ): KNodePromise<Int> {
        if (callback != null) {
            onListening(callback)
        }
        val owned = ownedHttpServer ?: return KNodePromise.reject(
            WsException(
                message = "Cannot call listen() on WebSocketServer configured with noServer=true or external httpServer",
                code = "ERR_WS_NOT_STANDALONE"
            ),
            eventLoop
        )
        if (owned.listening) {
            return KNodePromise.resolve(owned.address()?.port ?: port, eventLoop)
        }
        val existing = listeningPortPromise
        if (existing != null) return existing.promise

        val resolvers = KNodePromise.withResolvers<Int>(eventLoop)
        listeningPortPromise = resolvers

        var errSub: KNodeDisposable? = null
        owned.onListening {
            errSub?.dispose()
            val actualPort = owned.address()?.port ?: port
            emit("listening")
            resolvers.resolve(actualPort)
        }
        errSub = owned.onError { err ->
            resolvers.reject(err)
        }
        owned.listen(KNodeNetListenOptions(port = port, host = host, backlog = options.backlog), null)
        return resolvers.promise
    }

    suspend fun listenAwait(
        port: Int = options.port,
        host: String = options.host
    ): Int = awaitPromise(listen(port, host))

    fun handleUpgrade(
        request: WebSocketUpgradeRequest,
        socket: KNodeNetSocket,
        head: ByteArray = ByteArray(0),
        onComplete: ((WebSocketConnection) -> Unit)? = null
    ) {
        if (closedFlag) {
            rejectHttpUpgrade(socket, 503, "WebSocketServer is closing")
            return
        }

        val verifier = options.verifyClient
        if (verifier != null) {
            val allowed = try {
                verifier(request)
            } catch (err: Throwable) {
                if (listenerCount("error") > 0) emit("error", err)
                rejectHttpUpgrade(socket, 500, "Client verification error")
                return
            }
            if (!allowed) {
                rejectHttpUpgrade(socket, 401, "Unauthorized")
                return
            }
        }

        val handshake = try {
            WsHandshakeValidator.validateClientRequest(
                method = request.method,
                headers = request.headers,
                supportedProtocols = options.protocols,
                deflateConfig = options.perMessageDeflate,
                selectProtocol = options.selectProtocol
            )
        } catch (ex: WsException) {
            rejectHttpUpgrade(socket, ex.httpStatusCode ?: 400, ex.message)
            return
        } catch (t: Throwable) {
            rejectHttpUpgrade(socket, 400, t.message ?: "Bad WebSocket handshake request")
            return
        }

        val responseText = buildString {
            append("HTTP/1.1 101 Switching Protocols\r\n")
            for ((k, v) in handshake.responseHeaders) {
                append(k).append(": ").append(v).append("\r\n")
            }
            append("\r\n")
        }
        socket.write(KNodeBuffer.from(responseText, KNodeBufferEncoding.UTF8))

        val conn = WebSocketConnection(
            id = WsHttpServer.nextConnectionId(),
            request = request,
            socket = socket,
            protocol = handshake.protocol,
            extensions = handshake.responseHeaders["Sec-WebSocket-Extensions"],
            deflateConfig = handshake.deflateConfig,
            options = options,
            eventLoop = eventLoop
        )

        if (options.clientTracking) {
            lock.withLock { trackedClients.add(conn) }
            conn.onClose { _, _, _ ->
                lock.withLock { trackedClients.remove(conn) }
            }
        }

        onComplete?.invoke(conn)
        emit("connection", conn, request)
        conn.feedInitialBytes(head)
    }

    fun broadcast(
        text: String,
        predicate: ((WebSocketConnection) -> Boolean)? = null
    ): KNodePromise<Unit> {
        val targets = lock.withLock { trackedClients.toList() }
        val promises = ArrayList<KNodePromise<Unit>>()
        for (client in targets) {
            if (!client.isOpen) continue
            if (predicate == null || predicate(client)) {
                promises.add(client.send(text))
            }
        }
        return if (promises.isEmpty()) KNodePromise.resolve(Unit, eventLoop) else KNodePromise.all(promises).then { Unit }
    }

    fun broadcast(
        bytes: ByteArray,
        predicate: ((WebSocketConnection) -> Boolean)? = null
    ): KNodePromise<Unit> {
        val targets = lock.withLock { trackedClients.toList() }
        val promises = ArrayList<KNodePromise<Unit>>()
        for (client in targets) {
            if (!client.isOpen) continue
            if (predicate == null || predicate(client)) {
                promises.add(client.send(bytes))
            }
        }
        return if (promises.isEmpty()) KNodePromise.resolve(Unit, eventLoop) else KNodePromise.all(promises).then { Unit }
    }

    fun close(
        code: Int = WsCloseCode.GOING_AWAY.code,
        reason: String = "Server closing"
    ): KNodePromise<Unit> {
        if (closedFlag) {
            return KNodePromise.resolve(Unit, eventLoop)
        }
        closedFlag = true
        attachedUpgradeSub?.dispose()
        attachedUpgradeSub = null

        val active = lock.withLock { trackedClients.toList() }
        val clientCloses = active.map { conn ->
            conn.close(code, reason).catchError { Unit }
        }
        val allClientsClosed = if (clientCloses.isEmpty()) {
            KNodePromise.resolve(Unit, eventLoop)
        } else {
            KNodePromise.all(clientCloses).then { Unit }
        }

        val owned = ownedHttpServer
        return allClientsClosed.thenCompose {
            if (owned != null) {
                owned.close()
            } else {
                emit("close")
                KNodePromise.resolve(Unit, eventLoop)
            }
        }
    }

    suspend fun closeAwait(
        code: Int = WsCloseCode.GOING_AWAY.code,
        reason: String = "Server closing"
    ) {
        awaitPromise(close(code, reason))
    }

    fun onConnection(listener: (connection: WebSocketConnection, request: WebSocketUpgradeRequest) -> Unit): KNodeDisposable =
        subscribe("connection", KNodeEventListener { args ->
            val conn = args.getOrNull(0) as? WebSocketConnection ?: return@KNodeEventListener
            val req = args.getOrNull(1) as? WebSocketUpgradeRequest ?: conn.request
            listener(conn, req)
        })

    fun onListening(listener: () -> Unit): KNodeDisposable =
        subscribe("listening", KNodeEventListener { listener() })

    fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        subscribe("error", KNodeEventListener { args ->
            val err = args.firstOrNull() as? Throwable ?: return@KNodeEventListener
            listener(err)
        })

    fun onClose(listener: () -> Unit): KNodeDisposable =
        subscribe("close", KNodeEventListener { listener() })

    private fun matchesPath(requestPath: String): Boolean {
        val expected = options.path ?: return true
        return requestPath == expected
    }

    private fun rejectHttpUpgrade(socket: KNodeNetSocket, statusCode: Int, message: String) {
        val reasonPhrase = when (statusCode) {
            401 -> "Unauthorized"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            426 -> "Upgrade Required"
            500 -> "Internal Server Error"
            503 -> "Service Unavailable"
            else -> "Bad Request"
        }
        val body = message.encodeToByteArray()
        val header = buildString {
            append("HTTP/1.1 ").append(statusCode).append(' ').append(reasonPhrase).append("\r\n")
            if (statusCode == 426) {
                append("Sec-WebSocket-Version: ").append(WsHandshakeValidator.WEBSOCKET_VERSION).append("\r\n")
            }
            append("Connection: close\r\n")
            append("Content-Type: text/plain; charset=utf-8\r\n")
            append("Content-Length: ").append(body.size).append("\r\n")
            append("\r\n")
        }
        socket.write(KNodeBuffer.from(header, KNodeBufferEncoding.UTF8))
        if (body.isNotEmpty()) {
            socket.write(KNodeBuffer.wrap(body))
        }
        socket.flush().finallyDo {
            socket.destroy()
        }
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
}
