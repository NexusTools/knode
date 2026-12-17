package com.nexustools.knode.modules.http

import com.nexustools.knode.api.KNodeHttpIncomingMessage
import com.nexustools.knode.api.KNodeHttpServer
import com.nexustools.knode.api.KNodeHttpServerResponse
import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.model.KNodeHttpServerOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Node.js-compatible [KNodeHttpServer] dispatching incoming HTTP/1.x requests over
 * either plain TCP (`node:net`) or TLS (`node:tls`) transport servers.
 */
open class HttpServer internal constructor(
    private val transportServer: KNodeNetServer,
    private val wireBridge: Http1WireBridge,
    private val options: KNodeHttpServerOptions
) : KNodeEventEmitter(), KNodeHttpServer {
    private val lock = KNodePlatformLock()
    private val openSockets = HashSet<KNodeNetSocket>()
    private var closedFlag = false

    override val listening: Boolean
        get() = transportServer.listening

    override val isDisposed: Boolean
        get() = lock.withLock { closedFlag }

    init {
        transportServer.onConnection { socket ->
            handleConnection(socket)
        }
        transportServer.onListening { emit("listening") }
        transportServer.onError { err -> emit("error", err) }
        transportServer.onClose { emit("close") }
    }

    override fun listen(options: KNodeNetListenOptions, listeningListener: (() -> Unit)?): KNodeHttpServer {
        if (listeningListener != null) onListening(listeningListener)
        transportServer.listen(options, null)
        return this
    }

    override fun listen(port: Int, host: String, listeningListener: (() -> Unit)?): KNodeHttpServer =
        listen(KNodeNetListenOptions(port = port, host = host), listeningListener)

    override fun close(): KNodePromise<Unit> {
        val sockets = lock.withLock {
            closedFlag = true
            openSockets.toList()
        }
        for (sock in sockets) {
            sock.destroy()
        }
        return transportServer.close()
    }

    override fun address(): KNodeSocketAddress? = transportServer.address()

    override fun onRequest(listener: (KNodeHttpIncomingMessage, KNodeHttpServerResponse) -> Unit): KNodeDisposable =
        subscribe("request", KNodeEventListener { args ->
            val req = args.getOrNull(0) as? KNodeHttpIncomingMessage ?: return@KNodeEventListener
            val res = args.getOrNull(1) as? KNodeHttpServerResponse ?: return@KNodeEventListener
            listener(req, res)
        })

    override fun onListening(listener: () -> Unit): KNodeDisposable =
        subscribe("listening", KNodeEventListener { listener() })

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        subscribe("error", KNodeEventListener { args ->
            val err = args.firstOrNull() as? Throwable ?: return@KNodeEventListener
            listener(err)
        })

    override fun onClose(listener: () -> Unit): KNodeDisposable =
        subscribe("close", KNodeEventListener { listener() })

    override fun dispose() {
        close()
    }

    private fun handleConnection(socket: KNodeNetSocket) {
        if (lock.withLock { closedFlag }) {
            socket.destroy()
            return
        }
        lock.withLock { openSockets.add(socket) }
        socket.setKeepAlive(true, 30_000L)
        val parser = wireBridge.createParser(responseMode = false, maxHeaderBytes = options.maxHeaderSize)
        var currentReq: HttpIncomingMessage? = null
        var currentRes: HttpServerResponse? = null
        var keepAliveTimer: KNodeTimerHandle? = null

        fun cancelKeepAliveTimer() {
            keepAliveTimer?.cancel()
            keepAliveTimer = null
        }

        fun scheduleKeepAliveIdle() {
            cancelKeepAliveTimer()
            if (options.keepAliveTimeoutMs > 0L) {
                socket.unref()
                val t = KNodeEventLoop.current().setTimeout(options.keepAliveTimeoutMs) {
                    socket.destroy()
                }
                t.unref()
                keepAliveTimer = t
            }
        }

        socket.onData { chunk ->
            cancelKeepAliveTimer()
            socket.ref()
            val events = try {
                parser.feed(chunk.toByteArray())
            } catch (err: Throwable) {
                emit("clientError", err, socket)
                socket.destroy(err)
                return@onData
            }
            for (ev in events) {
                when (ev) {
                    is Http1ParseSignal.RequestHead -> {
                        val req = HttpIncomingMessage(
                            httpVersion = ev.httpVersion,
                            headerPairs = ev.headers,
                            method = ev.method,
                            url = ev.target,
                            statusCode = null,
                            statusMessage = null
                        )
                        currentReq = req
                        val connHdr = req.headers["connection"]
                        val closeConn = if (ev.httpVersion == "1.0") {
                            !connHdr.equals("keep-alive", ignoreCase = true)
                        } else {
                            connHdr.equals("close", ignoreCase = true)
                        }
                        lateinit var res: HttpServerResponse
                        res = HttpServerResponse(
                            socket = socket,
                            wireBridge = wireBridge,
                            requestMethod = ev.method,
                            closeAfterResponse = closeConn
                        ) { shouldClose ->
                            if (currentRes === res) {
                                currentRes = null
                            }
                            if (shouldClose || lock.withLock { closedFlag }) {
                                socket.end().catchError { /* Transport may already be closing */ }
                            } else {
                                scheduleKeepAliveIdle()
                            }
                        }
                        currentRes = res
                        emit("request", req, res)
                    }
                    is Http1ParseSignal.BodyChunk -> {
                        currentReq?.pushBodyChunk(ev.data)
                    }
                    is Http1ParseSignal.Trailers -> {
                        currentReq?.appendHeaderPairs(ev.headers)
                    }
                    Http1ParseSignal.MessageComplete -> {
                        currentReq?.markComplete()
                        currentReq = null
                    }
                    is Http1ParseSignal.ResponseHead -> Unit
                }
            }
        }

        socket.onEnd {
            cancelKeepAliveTimer()
            val tail = try {
                parser.finishOnEof()
            } catch (err: Throwable) {
                val activeReq = currentReq
                currentReq = null
                activeReq?.destroy(err)
                lock.withLock { openSockets.remove(socket) }
                emit("clientError", err, socket)
                socket.destroy()
                return@onEnd
            }
            for (ev in tail) {
                if (ev is Http1ParseSignal.BodyChunk) currentReq?.pushBodyChunk(ev.data)
                else if (ev is Http1ParseSignal.Trailers) currentReq?.appendHeaderPairs(ev.headers)
                else if (ev === Http1ParseSignal.MessageComplete) {
                    currentReq?.markComplete()
                    currentReq = null
                }
            }
            currentReq?.markComplete()
        }

        socket.onError { err ->
            cancelKeepAliveTimer()
            val activeRes = currentRes
            currentRes = null
            if (activeRes != null && !activeRes.isDisposed && !activeRes.isFinished && !activeRes.isWireComplete) {
                val destroyErr = if (activeRes.listenerCount("error") > 0) err else null
                activeRes.destroy(destroyErr)
            }
            lock.withLock { openSockets.remove(socket) }
            emit("clientError", err, socket)
            socket.destroy()
        }

        socket.onClose {
            cancelKeepAliveTimer()
            val activeRes = currentRes
            currentRes = null
            if (activeRes != null && !activeRes.isDisposed && !activeRes.isFinished && !activeRes.isWireComplete) {
                activeRes.destroy()
            }
            lock.withLock { openSockets.remove(socket) }
        }
    }
}
