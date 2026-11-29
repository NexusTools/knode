package com.nexustools.knode.socketio.server

import com.nexustools.knode.api.KNodeHttpIncomingMessage
import com.nexustools.knode.api.KNodeHttpServer
import com.nexustools.knode.api.KNodeHttpServerResponse
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.modules.url.URL
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.websockets.common.WsCryptoHelper
import com.nexustools.knode.websockets.server.WebSocketServer
import com.nexustools.knode.websockets.server.WebSocketServerOptions
import com.nexustools.knode.websockets.server.WsHttpServer
import com.nexustools.knode.websockets.server.WsUpgradeEmitter
import kotlinx.coroutines.delay

/**
 * Engine.IO v4 server attaching HTTP polling and WebSocket upgrades onto [WsHttpServer]
 * and [WebSocketServer] cleanly on a single shared listening port.
 */
open class EngineIoServer(
    val options: SocketIoServerOptions = SocketIoServerOptions()
) : KNodeEventEmitter() {
    val eventLoop: KNodeEventLoop = options.loop ?: KNodeEventLoop.current()

    private val sessions = LinkedHashMap<String, EngineIoServerSession>()
    private val normalizedPath = normalizeEnginePath(options.path)
    private val normalizedPathNoSlash = normalizedPath.trimEnd('/')

    private val attachedHttpServer: KNodeHttpServer
    private val ownsHttpServer: Boolean
    private val wsServer: WebSocketServer

    private var requestSub: KNodeDisposable? = null
    private var upgradeSub: KNodeDisposable? = null
    private var closedFlag = false

    val httpServer: KNodeHttpServer
        get() = attachedHttpServer

    val listening: Boolean
        get() = attachedHttpServer.listening

    val clientCount: Int
        get() = sessions.size

    init {
        val external = options.httpServer
        if (external != null) {
            if (external !is WsUpgradeEmitter) {
                throw IllegalArgumentException(
                    "Attached KNodeHttpServer must implement WsUpgradeEmitter (use WsHttpServer.create or leave httpServer = null)"
                )
            }
            attachedHttpServer = external
            ownsHttpServer = false
        } else {
            attachedHttpServer = if (options.tlsOptions != null) {
                WsHttpServer.createTls(options.tlsOptions)
            } else {
                WsHttpServer.create()
            }
            ownsHttpServer = true
        }

        wsServer = WebSocketServer(
            WebSocketServerOptions(
                noServer = true,
                perMessageDeflate = options.perMessageDeflate,
                maxPayloadBytes = options.maxHttpBufferSize,
                clientTracking = true,
                loop = eventLoop
            )
        )

        requestSub = attachedHttpServer.onRequest { req, res ->
            handleHttpRequest(req, res)
        }

        val upgradeEmitter = attachedHttpServer as WsUpgradeEmitter
        upgradeSub = upgradeEmitter.onUpgrade { upgradeReq, socket, head ->
            val parsed = upgradeReq.parsedUrl
            if (!matchesPath(parsed.pathname)) {
                return@onUpgrade
            }
            val transport = parsed.searchParams.get("transport")?.lowercase()
            if (transport != "websocket") {
                socket.destroy()
                return@onUpgrade
            }
            val eioVersion = parsed.searchParams.get("EIO")
            if (eioVersion != null && eioVersion != "4") {
                socket.destroy()
                return@onUpgrade
            }
            val sid = parsed.searchParams.get("sid")
            if (sid != null) {
                val existing = sessions[sid]
                if (existing == null) {
                    socket.destroy()
                    return@onUpgrade
                }
                wsServer.handleUpgrade(upgradeReq, socket, head) { wsConn ->
                    existing.attachWebSocket(wsConn, directWithoutPolling = false)
                }
            } else {
                val queryMap = extractQueryMap(parsed)
                val newSid = generateSid()
                val session = createSession(
                    sid = newSid,
                    url = upgradeReq.url,
                    headers = upgradeReq.headers,
                    query = queryMap,
                    remoteAddress = upgradeReq.remoteAddress,
                    secure = options.tlsOptions != null
                )
                wsServer.handleUpgrade(upgradeReq, socket, head) { wsConn ->
                    emit("connection", session)
                    session.attachWebSocket(wsConn, directWithoutPolling = true)
                }
            }
        }
    }

    fun listen(
        port: Int = options.port,
        host: String = options.host,
        callback: (() -> Unit)? = null
    ): KNodePromise<Int> {
        val resolvers = KNodePromise.withResolvers<Int>(eventLoop)
        if (callback != null) {
            onListening(callback)
        }
        if (attachedHttpServer.listening) {
            val boundPort = attachedHttpServer.address()?.port ?: port
            resolvers.resolve(boundPort)
            return resolvers.promise
        }
        var errSub: KNodeDisposable? = null
        attachedHttpServer.onListening {
            errSub?.dispose()
            val boundPort = attachedHttpServer.address()?.port ?: port
            emit("listening")
            resolvers.resolve(boundPort)
        }
        errSub = attachedHttpServer.onError { err ->
            resolvers.reject(err)
        }
        attachedHttpServer.listen(KNodeNetListenOptions(port = port, host = host), null)
        return resolvers.promise
    }

    suspend fun listenAwait(
        port: Int = options.port,
        host: String = options.host
    ): Int = awaitPromise(listen(port, host))

    fun address(): KNodeSocketAddress? = attachedHttpServer.address()

    fun close(): KNodePromise<Unit> {
        if (closedFlag) return KNodePromise.resolve(Unit, eventLoop)
        closedFlag = true
        requestSub?.dispose()
        requestSub = null
        upgradeSub?.dispose()
        upgradeSub = null

        val allSessions = sessions.values.toList()
        sessions.clear()
        for (sess in allSessions) {
            sess.closeSession("server shutting down", sendClosePacket = true)
        }

        return wsServer.close().thenCompose {
            if (ownsHttpServer) {
                attachedHttpServer.close()
            } else {
                emit("close")
                KNodePromise.resolve(Unit, eventLoop)
            }
        }
    }

    suspend fun closeAwait() {
        awaitPromise(close())
    }

    internal fun onConnection(listener: (EngineIoServerSession) -> Unit): KNodeDisposable =
        subscribe("connection", KNodeEventListener { args ->
            val sess = args.firstOrNull() as? EngineIoServerSession ?: return@KNodeEventListener
            listener(sess)
        })

    fun onListening(listener: () -> Unit): KNodeDisposable =
        subscribe("listening", KNodeEventListener { listener() })

    fun onClose(listener: () -> Unit): KNodeDisposable =
        subscribe("close", KNodeEventListener { listener() })

    private fun handleHttpRequest(req: KNodeHttpIncomingMessage, res: KNodeHttpServerResponse) {
        val rawUrl = req.url ?: "/"
        val host = req.headers["host"] ?: "localhost"
        val parsed = URL(rawUrl, "http://$host")
        if (!matchesPath(parsed.pathname)) {
            if (ownsHttpServer) {
                res.statusCode = 404
                res.end()
            }
            return
        }

        if (req.method.equals("OPTIONS", ignoreCase = true)) {
            val origin = options.corsAllowOrigin
            if (origin != null) {
                res.setHeader("Access-Control-Allow-Origin", if (origin == "*") (req.headers["origin"] ?: "*") else origin)
                res.setHeader("Access-Control-Allow-Credentials", "true")
                res.setHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
                res.setHeader("Access-Control-Allow-Headers", "Content-Type")
            }
            res.statusCode = 204
            res.end()
            return
        }

        val eioVersion = parsed.searchParams.get("EIO")
        if (eioVersion != "4") {
            EngineIoServerSession.writeErrorResponse(res, 400, 5, "Unsupported Engine.IO protocol version '$eioVersion'")
            return
        }

        val transport = parsed.searchParams.get("transport")?.lowercase()
        if (transport != "polling") {
            EngineIoServerSession.writeErrorResponse(res, 400, 0, "Transport unknown: '$transport'")
            return
        }

        val sid = parsed.searchParams.get("sid")
        if (req.method.equals("GET", ignoreCase = true)) {
            if (sid == null) {
                val queryMap = extractQueryMap(parsed)
                val newSid = generateSid()
                val session = createSession(
                    sid = newSid,
                    url = rawUrl,
                    headers = req.headers,
                    query = queryMap,
                    remoteAddress = null,
                    secure = options.tlsOptions != null
                )
                emit("connection", session)
                session.handlePollGet(req, res)
            } else {
                val session = sessions[sid]
                if (session == null) {
                    EngineIoServerSession.writeErrorResponse(res, 400, 1, "Session ID unknown")
                    return
                }
                session.handlePollGet(req, res)
            }
            return
        }

        if (req.method.equals("POST", ignoreCase = true)) {
            if (sid == null) {
                EngineIoServerSession.writeErrorResponse(res, 400, 1, "Missing sid for polling POST")
                return
            }
            val session = sessions[sid]
            if (session == null) {
                EngineIoServerSession.writeErrorResponse(res, 400, 1, "Session ID unknown")
                return
            }
            req.readAll().then(
                onFulfilled = { bodyBuf ->
                    val rawBytes = bodyBuf.toByteArray()
                    if (rawBytes.size.toLong() > options.maxHttpBufferSize) {
                        EngineIoServerSession.writeErrorResponse(res, 413, 4, "Payload too large")
                    } else {
                        session.handlePollPost(rawBytes.decodeToString(), req, res)
                    }
                },
                onRejected = { err ->
                    EngineIoServerSession.writeErrorResponse(res, 400, 2, err.message ?: "Failed reading request body")
                }
            )
            return
        }

        EngineIoServerSession.writeErrorResponse(res, 405, 0, "Method not allowed")
    }

    private fun createSession(
        sid: String,
        url: String,
        headers: Map<String, String>,
        query: Map<String, String>,
        remoteAddress: String?,
        secure: Boolean
    ): EngineIoServerSession {
        val session = EngineIoServerSession(
            sid = sid,
            options = options,
            eventLoop = eventLoop,
            initialUrl = url,
            headers = headers,
            query = query,
            remoteAddress = remoteAddress,
            secure = secure
        )
        sessions[sid] = session
        session.onClose {
            sessions.remove(sid)
        }
        return session
    }

    private fun matchesPath(pathname: String): Boolean =
        pathname == normalizedPath || (normalizedPathNoSlash.isNotEmpty() && pathname == normalizedPathNoSlash)

    private fun normalizeEnginePath(raw: String): String {
        var p = raw.trim()
        if (p.isEmpty()) return "/socket.io/"
        if (!p.startsWith("/")) p = "/$p"
        if (!p.endsWith("/")) p = "$p/"
        return p
    }

    private fun extractQueryMap(parsed: URL): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for ((k, v) in parsed.searchParams.entries()) {
            out[k] = v
        }
        return out
    }

    private fun generateSid(): String =
        WsCryptoHelper.randomBytes(15).toString(KNodeBufferEncoding.BASE64URL)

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
}
