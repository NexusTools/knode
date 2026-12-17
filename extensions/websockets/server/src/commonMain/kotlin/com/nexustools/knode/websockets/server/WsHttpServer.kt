package com.nexustools.knode.websockets.server

import com.nexustools.knode.api.KNodeHttpIncomingMessage
import com.nexustools.knode.api.KNodeHttpServer
import com.nexustools.knode.api.KNodeHttpServerResponse
import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeHttpServerOptions
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.modules.http.KNodeHttp
import com.nexustools.knode.modules.net.KNodeNet
import com.nexustools.knode.modules.tls.KNodeTls
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.websockets.common.WsCryptoHelper
import com.nexustools.knode.websockets.common.WsException

/**
 * HTTP/1.1 & HTTPS server wrapper combining [KNodeHttp.createTransportServer] with [WsUpgradeEmitter]
 * so WebSocket upgrade requests and regular HTTP requests (such as Socket.IO polling) can share
 * the exact same listening socket without port conflicts.
 */
open class WsHttpServer(
    private val transportServer: KNodeNetServer,
    private val httpOptions: KNodeHttpServerOptions = KNodeHttpServerOptions(),
    requestListener: ((KNodeHttpIncomingMessage, KNodeHttpServerResponse) -> Unit)? = null
) : KNodeEventEmitter(), KNodeHttpServer, WsUpgradeEmitter {
    private val muxServer = MuxNetServer(transportServer)
    private val innerHttpServer: KNodeHttpServer = KNodeHttp.createTransportServer(
        transportServer = muxServer,
        options = httpOptions,
        requestListener = requestListener
    )
    private var closedFlag = false

    override val listening: Boolean
        get() = transportServer.listening

    override val isDisposed: Boolean
        get() = closedFlag || innerHttpServer.isDisposed

    init {
        transportServer.onConnection { rawSocket ->
            sniffInitialConnection(rawSocket)
        }
        innerHttpServer.onListening { emit("listening") }
        innerHttpServer.onError { err ->
            if (listenerCount("error") > 0) emit("error", err)
        }
        innerHttpServer.onClose { emit("close") }
    }

    override fun listen(
        options: KNodeNetListenOptions,
        listeningListener: (() -> Unit)?
    ): KNodeHttpServer {
        if (listeningListener != null) {
            onListening(listeningListener)
        }
        innerHttpServer.listen(options, null)
        return this
    }

    override fun listen(
        port: Int,
        host: String,
        listeningListener: (() -> Unit)?
    ): KNodeHttpServer = listen(KNodeNetListenOptions(port = port, host = host), listeningListener)

    override fun close(): KNodePromise<Unit> {
        closedFlag = true
        return innerHttpServer.close()
    }

    override fun address(): KNodeSocketAddress? = innerHttpServer.address()

    override fun onRequest(
        listener: (KNodeHttpIncomingMessage, KNodeHttpServerResponse) -> Unit
    ): KNodeDisposable = innerHttpServer.onRequest(listener)

    override fun onListening(listener: () -> Unit): KNodeDisposable =
        subscribe("listening", KNodeEventListener { listener() })

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        subscribe("error", KNodeEventListener { args ->
            val err = args.firstOrNull() as? Throwable
            if (err != null) listener(err)
        })

    override fun onClose(listener: () -> Unit): KNodeDisposable =
        subscribe("close", KNodeEventListener { listener() })

    override fun onUpgrade(
        listener: (request: WebSocketUpgradeRequest, socket: KNodeNetSocket, head: ByteArray) -> Unit
    ): KNodeDisposable = subscribe("upgrade", KNodeEventListener { args ->
        val req = args.getOrNull(0) as? WebSocketUpgradeRequest ?: return@KNodeEventListener
        val sock = args.getOrNull(1) as? KNodeNetSocket ?: return@KNodeEventListener
        val head = args.getOrNull(2) as? ByteArray ?: ByteArray(0)
        listener(req, sock, head)
    })

    override fun dispose() {
        close()
    }

    private fun sniffInitialConnection(rawSocket: KNodeNetSocket) {
        if (closedFlag) {
            rawSocket.destroy()
            return
        }
        var accumulated = ByteArray(0)
        var finished = false
        var endedWhileSniffing = false
        var errorWhileSniffing: Throwable? = null

        var dataSub: KNodeDisposable? = null
        var endSub: KNodeDisposable? = null
        var errSub: KNodeDisposable? = null
        var closeSub: KNodeDisposable? = null

        fun cleanupSniffer() {
            dataSub?.dispose()
            endSub?.dispose()
            errSub?.dispose()
            closeSub?.dispose()
        }

        fun rejectHeaderOverflow() {
            finished = true
            cleanupSniffer()
            rawSocket.write(
                KNodeBuffer.from(
                    "HTTP/1.1 431 Request Header Fields Too Large\r\nConnection: close\r\nContent-Length: 0\r\n\r\n",
                    KNodeBufferEncoding.UTF8
                )
            )
            rawSocket.end()
        }

        dataSub = rawSocket.onData { chunk ->
            if (finished) return@onData
            val chunkBytes = chunk.toByteArray()
            val next = ByteArray(accumulated.size + chunkBytes.size)
            accumulated.copyInto(next)
            chunkBytes.copyInto(next, destinationOffset = accumulated.size)
            accumulated = next

            val headSep = findHttpHeadEnd(accumulated)
            if (headSep == null) {
                if (accumulated.size > httpOptions.maxHeaderSize) {
                    rejectHeaderOverflow()
                }
                return@onData
            }

            val headEnd = headSep.first
            if (headEnd > httpOptions.maxHeaderSize) {
                rejectHeaderOverflow()
                return@onData
            }

            finished = true
            cleanupSniffer()
            val bodyStart = headSep.second
            val headText = accumulated.copyOfRange(0, headEnd).decodeToString()
            val remainder = if (bodyStart < accumulated.size) {
                accumulated.copyOfRange(bodyStart, accumulated.size)
            } else {
                ByteArray(0)
            }

            val parsed = parseHttpRequestHead(headText, rawSocket)
            val isUpgrade = parsed != null &&
                parsed.headers["upgrade"] != null &&
                hasHeaderToken(parsed.headers["connection"], "upgrade")

            if (isUpgrade && parsed != null) {
                if (listenerCount("upgrade") > 0) {
                    emit("upgrade", parsed, rawSocket, remainder)
                } else {
                    rawSocket.write(
                        KNodeBuffer.from(
                            "HTTP/1.1 400 Bad Request\r\nConnection: close\r\nContent-Length: 0\r\n\r\n",
                            KNodeBufferEncoding.UTF8
                        )
                    )
                    rawSocket.end()
                }
            } else {
                val prefixed = PrefixedNetSocket(
                    delegate = rawSocket,
                    initialBytes = accumulated,
                    endedInitially = endedWhileSniffing,
                    initialError = errorWhileSniffing
                )
                muxServer.dispatchConnection(prefixed)
            }
        }

        endSub = rawSocket.onEnd {
            if (finished) return@onEnd
            endedWhileSniffing = true
            if (accumulated.isEmpty()) {
                finished = true
                cleanupSniffer()
            } else {
                finished = true
                cleanupSniffer()
                val prefixed = PrefixedNetSocket(rawSocket, accumulated, endedInitially = true, initialError = null)
                muxServer.dispatchConnection(prefixed)
            }
        }

        errSub = rawSocket.onError { err ->
            if (finished) return@onError
            errorWhileSniffing = err
            finished = true
            cleanupSniffer()
            rawSocket.destroy(err)
        }

        closeSub = rawSocket.onClose {
            if (!finished) {
                finished = true
                cleanupSniffer()
            }
        }
    }

    private fun findHttpHeadEnd(buf: ByteArray): Pair<Int, Int>? {
        for (i in 0..buf.size - 4) {
            if (buf[i] == CR && buf[i + 1] == LF && buf[i + 2] == CR && buf[i + 3] == LF) {
                return i to (i + 4)
            }
        }
        for (i in 0..buf.size - 2) {
            if (buf[i] == LF && buf[i + 1] == LF) {
                return i to (i + 2)
            }
        }
        return null
    }

    private fun parseHttpRequestHead(headText: String, socket: KNodeNetSocket): WebSocketUpgradeRequest? {
        val lines = headText.replace("\r\n", "\n").split('\n')
        if (lines.isEmpty()) return null
        val reqLine = lines[0].trim()
        val parts = reqLine.split(' ')
        if (parts.size < 3) return null
        val method = parts[0].trim()
        val target = parts[1].trim()
        val versionPart = parts[2].trim()
        val httpVersion = if (versionPart.startsWith("HTTP/", ignoreCase = true)) {
            versionPart.substring(5)
        } else {
            versionPart
        }

        val headers = LinkedHashMap<String, String>()
        val rawHeaders = ArrayList<String>((lines.size - 1) * 2)
        for (i in 1 until lines.size) {
            val line = lines[i]
            if (line.isEmpty()) continue
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val rawName = line.substring(0, colon).trim()
            val value = line.substring(colon + 1).trim()
            rawHeaders.add(rawName)
            rawHeaders.add(value)
            val lower = rawName.lowercase()
            val prev = headers[lower]
            headers[lower] = if (prev == null) value else "$prev, $value"
        }

        return WebSocketUpgradeRequest(
            method = method,
            url = target,
            httpVersion = httpVersion,
            headers = headers,
            rawHeaders = rawHeaders,
            socket = socket
        )
    }

    private fun hasHeaderToken(headerValue: String?, expectedLower: String): Boolean {
        if (headerValue.isNullOrBlank()) return false
        return headerValue.split(',').any { it.trim().lowercase() == expectedLower }
    }

    private class MuxNetServer(
        private val realServer: KNodeNetServer
    ) : KNodeEventEmitter(), KNodeNetServer {
        override val listening: Boolean
            get() = realServer.listening

        override var maxConnections: Int?
            get() = realServer.maxConnections
            set(value) {
                realServer.maxConnections = value
            }

        override val isDisposed: Boolean
            get() = realServer.isDisposed

        override fun listen(options: KNodeNetListenOptions, listeningListener: (() -> Unit)?): KNodeNetServer {
            realServer.listen(options, listeningListener)
            return this
        }

        override fun listen(port: Int, host: String, listeningListener: (() -> Unit)?): KNodeNetServer {
            realServer.listen(port, host, listeningListener)
            return this
        }

        override fun close(): KNodePromise<Unit> = realServer.close()

        override fun address(): KNodeSocketAddress? = realServer.address()

        override fun getConnections(): KNodePromise<Int> = realServer.getConnections()

        override fun ref(): KNodeNetServer {
            realServer.ref()
            return this
        }

        override fun unref(): KNodeNetServer {
            realServer.unref()
            return this
        }

        override fun onConnection(listener: (KNodeNetSocket) -> Unit): KNodeDisposable =
            subscribe("connection", KNodeEventListener { args ->
                val s = args.firstOrNull() as? KNodeNetSocket ?: return@KNodeEventListener
                listener(s)
            })

        override fun onListening(listener: () -> Unit): KNodeDisposable = realServer.onListening(listener)

        override fun onError(listener: (Throwable) -> Unit): KNodeDisposable = realServer.onError(listener)

        override fun onClose(listener: () -> Unit): KNodeDisposable = realServer.onClose(listener)

        override fun dispose() {
            realServer.dispose()
        }

        fun dispatchConnection(socket: KNodeNetSocket) {
            emit("connection", socket)
        }
    }

    private class PrefixedNetSocket(
        private val delegate: KNodeNetSocket,
        private val initialBytes: ByteArray,
        private val endedInitially: Boolean,
        private val initialError: Throwable?
    ) : KNodeNetSocket {
        private var initialDelivered = false

        override val localAddress: String? get() = delegate.localAddress
        override val localPort: Int? get() = delegate.localPort
        override val remoteAddress: String? get() = delegate.remoteAddress
        override val remotePort: Int? get() = delegate.remotePort
        override val remoteFamily: String? get() = delegate.remoteFamily
        override val connecting: Boolean get() = delegate.connecting
        override val destroyed: Boolean get() = delegate.destroyed
        override val isReadable: Boolean get() = delegate.isReadable
        override val isPaused: Boolean get() = delegate.isPaused
        override val isEnded: Boolean get() = delegate.isEnded
        override val bytesRead: Long get() = delegate.bytesRead
        override val isWritable: Boolean get() = delegate.isWritable
        override val isFinished: Boolean get() = delegate.isFinished
        override val bytesWritten: Long get() = delegate.bytesWritten
        override var highWaterMark: Int
            get() = delegate.highWaterMark
            set(value) { delegate.highWaterMark = value }
        override var byteOrder: KNodeByteOrder
            get() = delegate.byteOrder
            set(value) { delegate.byteOrder = value }
        override val allowHalfOpen: Boolean get() = delegate.allowHalfOpen
        override val isDisposed: Boolean get() = delegate.isDisposed

        override fun connect(options: KNodeNetConnectOptions, connectionListener: (() -> Unit)?): KNodeNetSocket =
            delegate.connect(options, connectionListener)

        override fun address(): KNodeSocketAddress? = delegate.address()

        override fun setTimeout(timeoutMs: Long, callback: (() -> Unit)?): KNodeNetSocket =
            delegate.setTimeout(timeoutMs, callback)

        override fun setNoDelay(noDelay: Boolean): KNodeNetSocket = delegate.setNoDelay(noDelay)

        override fun setKeepAlive(enable: Boolean, initialDelayMs: Long): KNodeNetSocket =
            delegate.setKeepAlive(enable, initialDelayMs)

        override fun ref(): KNodeNetSocket = delegate.ref()

        override fun unref(): KNodeNetSocket = delegate.unref()

        override fun destroy(error: Throwable?): KNodeNetSocket = delegate.destroy(error)

        override fun closeSocket(): KNodePromise<Unit> = delegate.closeSocket()

        override fun read(maxBytes: Int): KNodePromise<KNodeBuffer?> = delegate.read(maxBytes)

        override fun readAll(): KNodePromise<KNodeBuffer> = delegate.readAll()

        override fun pause(): KNodeNetSocket {
            delegate.pause()
            return this
        }

        override fun resume(): KNodeNetSocket {
            delegate.resume()
            return this
        }

        override fun unshift(buffer: KNodeBuffer) = delegate.unshift(buffer)

        override fun pipe(destination: KNodeWritable, endDestination: Boolean): KNodePromise<Long> =
            delegate.pipe(destination, endDestination)

        override fun write(buffer: KNodeBuffer): Boolean = delegate.write(buffer)

        override fun flush(): KNodePromise<Unit> = delegate.flush()

        override fun end(finalBuffer: KNodeBuffer?): KNodePromise<Unit> = delegate.end(finalBuffer)

        override fun onData(listener: (KNodeBuffer) -> Unit): KNodeDisposable {
            val sub = delegate.onData(listener)
            if (!initialDelivered) {
                initialDelivered = true
                if (initialBytes.isNotEmpty()) {
                    listener(KNodeBuffer.wrap(initialBytes))
                }
            }
            return sub
        }

        override fun onEnd(listener: () -> Unit): KNodeDisposable {
            val sub = delegate.onEnd(listener)
            if (endedInitially) {
                KNodeEventLoop.currentOrNull()?.enqueuePendingCallback { listener() }
            }
            return sub
        }

        override fun onError(listener: (Throwable) -> Unit): KNodeDisposable {
            val sub = delegate.onError(listener)
            if (initialError != null) {
                KNodeEventLoop.currentOrNull()?.enqueuePendingCallback { listener(initialError) }
            }
            return sub
        }

        override fun onClose(listener: () -> Unit): KNodeDisposable = delegate.onClose(listener)
        override fun onDrain(listener: () -> Unit): KNodeDisposable = delegate.onDrain(listener)
        override fun onFinish(listener: () -> Unit): KNodeDisposable = delegate.onFinish(listener)
        override fun onConnect(listener: () -> Unit): KNodeDisposable = delegate.onConnect(listener)
        override fun onTimeout(listener: () -> Unit): KNodeDisposable = delegate.onTimeout(listener)
        override fun onLookup(
            listener: (err: Throwable?, address: String?, family: Int?, host: String?) -> Unit
        ): KNodeDisposable = delegate.onLookup(listener)

        override fun close(): KNodePromise<Unit> = delegate.close()
        override fun dispose() = delegate.dispose()
    }

    companion object {
        private const val CR: Byte = 13
        private const val LF: Byte = 10

        fun create(
            options: KNodeHttpServerOptions = KNodeHttpServerOptions(),
            requestListener: ((KNodeHttpIncomingMessage, KNodeHttpServerResponse) -> Unit)? = null
        ): WsHttpServer {
            val tcp = KNodeNet.createServer()
            return WsHttpServer(tcp, options, requestListener)
        }

        fun createTls(
            tlsOptions: KNodeTlsOptions,
            options: KNodeHttpServerOptions = KNodeHttpServerOptions(),
            requestListener: ((KNodeHttpIncomingMessage, KNodeHttpServerResponse) -> Unit)? = null
        ): WsHttpServer {
            val tls = KNodeTls.createServer(tlsOptions, null)
            return WsHttpServer(tls, options, requestListener)
        }

        internal fun nextConnectionId(): String =
            WsCryptoHelper.randomBytes(12).toString(KNodeBufferEncoding.HEX)
    }
}
