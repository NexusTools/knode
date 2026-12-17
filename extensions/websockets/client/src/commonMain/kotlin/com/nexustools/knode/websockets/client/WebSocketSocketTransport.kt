package com.nexustools.knode.websockets.client

import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.api.KNodeTlsSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.modules.net.KNodeNet
import com.nexustools.knode.modules.tls.KNodeTls
import com.nexustools.knode.modules.url.URL
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.promise.KNodePromiseResolvers
import com.nexustools.knode.websockets.common.WsClientHandshakeInfo
import com.nexustools.knode.websockets.common.WsCloseCode
import com.nexustools.knode.websockets.common.WsDecodedEvent
import com.nexustools.knode.websockets.common.WsException
import com.nexustools.knode.websockets.common.WsFrameEncoder
import com.nexustools.knode.websockets.common.WsFrameParser
import com.nexustools.knode.websockets.common.WsHandshakeValidator
import com.nexustools.knode.websockets.common.WsMessageAssembler
import com.nexustools.knode.websockets.common.WsOpcode
import com.nexustools.knode.websockets.common.WsPerMessageDeflate
import com.nexustools.knode.websockets.common.WsReadyState

/**
 * Raw RFC 6455 WebSocket transport layered over [KNodeNet] and [KNodeTls] sockets.
 */
internal class WebSocketSocketTransport(
    private val initialUrl: String,
    private val options: WebSocketClientOptions,
    private val loop: KNodeEventLoop,
    private val callbacks: WebSocketTransportCallbacks
) : WebSocketTransport {
    private var state: WsReadyState = WsReadyState.CONNECTING
    private var handshakeCompleted = false
    private var closeFrameSent = false
    private var closeFrameReceived = false
    private var closeEventEmitted = false
    private var closedCloseCode = WsCloseCode.ABNORMAL_CLOSURE.code
    private var closedCloseReason = ""
    private var closeResolvers: KNodePromiseResolvers<Unit>? = null
    private var handshakeTimer: KNodeTimerHandle? = null
    private var closeTimer: KNodeTimerHandle? = null
    private var pingTimer: KNodeTimerHandle? = null
    private var pingTimeoutTimer: KNodeTimerHandle? = null

    private var socket: KNodeNetSocket? = null
    private var clientHandshakeInfo: WsClientHandshakeInfo? = null
    private var handshakeHeaderBuffer = ByteArray(0)
    private var frameParser: WsFrameParser? = null
    private var assembler: WsMessageAssembler? = null
    private var deflate: WsPerMessageDeflate? = null

    private var negotiatedProtocol: String? = null
    private var negotiatedExtensions: String? = null
    private var negotiatedHeaders: Map<String, String> = emptyMap()
    private var negotiatedStatusCode: Int = 0

    private var queuedWriteBytes: Long = 0L
    private var drainWaiting = false
    private var currentUrl: String = initialUrl
    private var redirectCount: Int = 0

    override val protocol: String?
        get() = negotiatedProtocol

    override val extensions: String?
        get() = negotiatedExtensions

    override val bufferedAmount: Long
        get() = queuedWriteBytes.coerceAtLeast(0L)

    override val responseHeaders: Map<String, String>
        get() = negotiatedHeaders

    override val statusCode: Int
        get() = negotiatedStatusCode

    override fun connect() {
        connectToUrl(currentUrl)
    }

    private fun connectToUrl(targetUrl: String) {
        val parsed = try {
            URL(targetUrl)
        } catch (t: Throwable) {
            failBeforeOpen(
                WsException(
                    message = "Invalid WebSocket URL '$targetUrl': ${t.message}",
                    code = "ERR_WS_INVALID_URL",
                    cause = t
                )
            )
            return
        }

        val scheme = parsed.protocol.lowercase()
        val isTls = when (scheme) {
            "ws:", "http:" -> false
            "wss:", "https:" -> true
            else -> {
                failBeforeOpen(
                    WsException(
                        message = "Unsupported WebSocket URL scheme '$scheme' in '$targetUrl'",
                        code = "ERR_WS_INVALID_URL"
                    )
                )
                return
            }
        }

        val rawHost = parsed.hostname
        if (rawHost.isEmpty()) {
            failBeforeOpen(
                WsException(
                    message = "Missing hostname in WebSocket URL '$targetUrl'",
                    code = "ERR_WS_INVALID_URL"
                )
            )
            return
        }
        val connectHost = if (rawHost.startsWith("[") && rawHost.endsWith("]")) {
            rawHost.substring(1, rawHost.length - 1)
        } else {
            rawHost
        }
        val port = parsed.port.toIntOrNull() ?: if (isTls) 443 else 80
        val defaultPort = if (isTls) 443 else 80
        val hostHeader = if (port == defaultPort && parsed.port.isEmpty()) rawHost else "$rawHost:$port"
        val requestPath = (parsed.pathname.ifEmpty { "/" }) + parsed.search

        val info = WsHandshakeValidator.createClientHandshake(
            protocols = options.protocols,
            deflate = options.perMessageDeflate
        )
        clientHandshakeInfo = info
        handshakeHeaderBuffer = ByteArray(0)
        handshakeCompleted = false

        val reqHeaders = WsHandshakeValidator.buildClientRequestHeaders(
            hostHeader = hostHeader,
            clientInfo = info,
            extraHeaders = options.headers,
            origin = options.origin
        )

        val requestLineAndHeaders = buildString {
            append("GET ").append(requestPath).append(" HTTP/1.1\r\n")
            for ((k, v) in reqHeaders) {
                append(k).append(": ").append(v).append("\r\n")
            }
            append("\r\n")
        }

        startHandshakeTimer()

        val sock: KNodeNetSocket = if (isTls) {
            val baseTls = options.tlsOptions ?: KNodeTlsConnectOptions()
            val tlsOpts = baseTls.copy(
                port = port,
                host = connectHost,
                servername = baseTls.servername?.takeIf { it.isNotEmpty() && it != "127.0.0.1" } ?: connectHost,
                timeoutMs = options.handshakeTimeoutMs
            )
            KNodeTls.connect(tlsOpts, null)
        } else {
            KNodeNet.connect(
                KNodeNetConnectOptions(
                    port = port,
                    host = connectHost,
                    noDelay = true,
                    timeoutMs = options.handshakeTimeoutMs
                ),
                null
            )
        }
        socket = sock
        sock.setNoDelay(true)

        var requestSent = false
        fun sendUpgradeRequest() {
            if (requestSent || sock != socket || state == WsReadyState.CLOSED) return
            requestSent = true
            val buf = KNodeBuffer.from(requestLineAndHeaders, KNodeBufferEncoding.UTF8)
            sock.write(buf)
        }

        if (sock is KNodeTlsSocket) {
            sock.onSecureConnect { sendUpgradeRequest() }
        } else {
            sock.onConnect { sendUpgradeRequest() }
        }

        sock.onDrain {
            if (drainWaiting && queuedWriteBytes <= options.highWaterMarkBytes.toLong()) {
                drainWaiting = false
                callbacks.onDrain()
            }
        }

        sock.onTimeout {
            if (!handshakeCompleted) {
                failBeforeOpen(
                    WsException(
                        message = "WebSocket handshake timed out after ${options.handshakeTimeoutMs}ms",
                        code = "ERR_WS_HANDSHAKE_TIMEOUT"
                    )
                )
            }
        }

        sock.onError { err ->
            if (sock !== socket) return@onError
            if (!handshakeCompleted) {
                failBeforeOpen(err)
            } else if (state != WsReadyState.CLOSED) {
                callbacks.onError(err)
            }
        }

        sock.onData { chunk ->
            if (sock !== socket) return@onData
            onSocketData(sock, chunk.toByteArray())
        }

        sock.onEnd {
            if (sock !== socket) return@onEnd
            onSocketTerminated()
        }

        sock.onClose {
            if (sock !== socket) return@onClose
            onSocketTerminated()
        }
    }

    override fun sendText(text: String): KNodePromise<Unit> {
        val raw = text.encodeToByteArray()
        return sendDataMessage(WsOpcode.TEXT, raw)
    }

    override fun sendBinary(data: ByteArray): KNodePromise<Unit> =
        sendDataMessage(WsOpcode.BINARY, data)

    override fun ping(data: ByteArray): KNodePromise<Unit> {
        if (state != WsReadyState.OPEN) {
            return KNodePromise.reject(
                WsException("Cannot send PING when WebSocket state is $state", code = "ERR_WS_NOT_OPEN"),
                loop
            )
        }
        val frame = WsFrameEncoder.encodePing(payload = data, masked = true)
        return writeWireChunks(listOf(frame))
    }

    override fun pong(data: ByteArray): KNodePromise<Unit> {
        if (state != WsReadyState.OPEN && state != WsReadyState.CLOSING) {
            return KNodePromise.reject(
                WsException("Cannot send PONG when WebSocket state is $state", code = "ERR_WS_NOT_OPEN"),
                loop
            )
        }
        val frame = WsFrameEncoder.encodePong(payload = data, masked = true)
        return writeWireChunks(listOf(frame))
    }

    override fun close(code: Int, reason: String): KNodePromise<Unit> {
        if (state == WsReadyState.CLOSED) {
            return KNodePromise.resolve(Unit, loop)
        }
        if (closeResolvers != null) {
            return closeResolvers!!.promise
        }
        val resolvers = KNodePromise.withResolvers<Unit>(loop)
        closeResolvers = resolvers

        if (!handshakeCompleted) {
            state = WsReadyState.CLOSING
            cancelHandshakeTimer()
            socket?.destroy()
            emitClosedOnce(WsCloseCode.ABNORMAL_CLOSURE.code, reason, wasClean = false)
            resolvers.resolve(Unit)
            return resolvers.promise
        }

        state = WsReadyState.CLOSING
        stopKeepaliveTimers()
        sendCloseFrame(code, reason)
        startCloseTimer(code, reason)
        return resolvers.promise
    }

    override fun terminate() {
        cancelHandshakeTimer()
        cancelCloseTimer()
        stopKeepaliveTimers()
        val oldSock = socket
        socket = null
        deflate?.close()
        deflate = null
        state = WsReadyState.CLOSED
        oldSock?.destroy()
        emitClosedOnce(
            code = if (closeFrameReceived) closedCloseCode else WsCloseCode.ABNORMAL_CLOSURE.code,
            reason = if (closeFrameReceived) closedCloseReason else "",
            wasClean = closeFrameSent && closeFrameReceived
        )
        closeResolvers?.resolve(Unit)
    }

    private fun sendDataMessage(opcode: WsOpcode, rawPayload: ByteArray): KNodePromise<Unit> {
        if (state != WsReadyState.OPEN) {
            return KNodePromise.reject(
                WsException("WebSocket is not open (state=$state)", code = "ERR_WS_NOT_OPEN"),
                loop
            )
        }
        val defl = deflate
        val compressed: ByteArray
        val rsv1: Boolean
        if (defl != null && defl.shouldCompress(rawPayload.size)) {
            compressed = defl.compress(rawPayload)
            rsv1 = true
        } else {
            compressed = rawPayload
            rsv1 = false
        }

        val frames = WsFrameEncoder.encodeFragmented(
            opcode = opcode,
            payload = compressed,
            maxFragmentSize = options.fragmentThresholdBytes,
            masked = true,
            rsv1OnFirst = rsv1
        )
        return writeWireChunks(frames)
    }

    private fun writeWireChunks(chunks: List<ByteArray>): KNodePromise<Unit> {
        val sock = socket ?: return KNodePromise.reject(
            WsException("WebSocket socket is closed", code = "ERR_WS_NOT_OPEN"),
            loop
        )
        var totalSize = 0L
        for (chunk in chunks) {
            totalSize += chunk.size.toLong()
        }
        queuedWriteBytes += totalSize
        if (queuedWriteBytes > options.highWaterMarkBytes.toLong()) {
            drainWaiting = true
        }

        for (chunk in chunks) {
            val ok = sock.write(KNodeBuffer.wrap(chunk))
            if (!ok) {
                drainWaiting = true
            }
        }
        return sock.flush().then(
            onFulfilled = {
                queuedWriteBytes = (queuedWriteBytes - totalSize).coerceAtLeast(0L)
                if (drainWaiting && queuedWriteBytes <= options.highWaterMarkBytes.toLong()) {
                    drainWaiting = false
                    callbacks.onDrain()
                }
            },
            onRejected = { err ->
                queuedWriteBytes = (queuedWriteBytes - totalSize).coerceAtLeast(0L)
                throw err
            }
        )
    }

    private fun onSocketData(sock: KNodeNetSocket, chunk: ByteArray) {
        if (state == WsReadyState.CLOSED) return

        if (!handshakeCompleted) {
            val combined = ByteArray(handshakeHeaderBuffer.size + chunk.size)
            handshakeHeaderBuffer.copyInto(combined)
            chunk.copyInto(combined, destinationOffset = handshakeHeaderBuffer.size)
            handshakeHeaderBuffer = combined

            val separator = findHttpHeadEnd(handshakeHeaderBuffer)
            if (separator == null) {
                if (handshakeHeaderBuffer.size > MAX_HTTP_HEADER_BYTES) {
                    failBeforeOpen(
                        WsException(
                            message = "WebSocket handshake response headers exceed $MAX_HTTP_HEADER_BYTES bytes",
                            code = "ERR_WS_HEADER_TOO_LARGE"
                        )
                    )
                }
                return
            }

            val headEnd = separator.first
            val bodyStart = separator.second
            val headText = handshakeHeaderBuffer.copyOfRange(0, headEnd).decodeToString()
            val remainder = if (bodyStart < handshakeHeaderBuffer.size) {
                handshakeHeaderBuffer.copyOfRange(bodyStart, handshakeHeaderBuffer.size)
            } else {
                ByteArray(0)
            }
            handshakeHeaderBuffer = ByteArray(0)
            handleHandshakeResponseHead(sock, headText, remainder)
            return
        }

        handleFrameBytes(chunk)
    }

    private fun handleHandshakeResponseHead(sock: KNodeNetSocket, headText: String, remainder: ByteArray) {
        val parsed = try {
            parseHttpResponseHead(headText)
        } catch (t: Throwable) {
            failBeforeOpen(t)
            return
        }
        val statusCode = parsed.first
        val headers = parsed.second
        negotiatedStatusCode = statusCode
        negotiatedHeaders = headers

        if (statusCode in REDIRECT_STATUS_CODES && options.followRedirects) {
            val location = headers["location"]?.trim()
            if (!location.isNullOrEmpty() && redirectCount < options.maxRedirects) {
                cancelHandshakeTimer()
                redirectCount++
                val nextUrl = try {
                    URL(location, currentUrl).href
                } catch (err: Throwable) {
                    failBeforeOpen(
                        WsException(
                            message = "Invalid redirect Location URL '$location'",
                            httpStatusCode = statusCode,
                            code = "ERR_WS_INVALID_REDIRECT",
                            cause = err
                        )
                    )
                    return
                }
                currentUrl = nextUrl
                socket = null
                sock.destroy()
                connectToUrl(nextUrl)
                return
            }
        }

        val info = clientHandshakeInfo ?: return
        val result = try {
            WsHandshakeValidator.validateServerResponse(statusCode, headers, info)
        } catch (t: Throwable) {
            failBeforeOpen(t)
            return
        }

        cancelHandshakeTimer()
        handshakeCompleted = true
        state = WsReadyState.OPEN
        negotiatedProtocol = result.protocol
        negotiatedExtensions = headers["sec-websocket-extensions"]

        val deflConfig = result.deflateConfig
        val perMsgDeflate = if (deflConfig != null && deflConfig.enabled) {
            WsPerMessageDeflate(deflConfig, isServer = false)
        } else {
            null
        }
        deflate = perMsgDeflate
        frameParser = WsFrameParser(
            expectMasked = false,
            maxPayloadBytes = options.maxPayloadBytes,
            allowRsv1 = perMsgDeflate != null
        )
        assembler = WsMessageAssembler(
            maxMessageBytes = options.maxPayloadBytes,
            deflate = perMsgDeflate,
            validateUtf8 = true
        )

        callbacks.onOpen(result.protocol, statusCode, headers)
        startKeepaliveTimers()

        if (remainder.isNotEmpty() && state != WsReadyState.CLOSED) {
            handleFrameBytes(remainder)
        }
    }

    private fun handleFrameBytes(bytes: ByteArray) {
        val parser = frameParser ?: return
        val msgAssembler = assembler ?: return
        val events = try {
            val frames = parser.feed(bytes)
            msgAssembler.feed(frames)
        } catch (ex: WsException) {
            handleProtocolFailure(ex)
            return
        } catch (t: Throwable) {
            handleProtocolFailure(
                WsException(
                    message = t.message ?: "WebSocket frame decode failure",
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
                is WsDecodedEvent.Text -> callbacks.onText(event.text)
                is WsDecodedEvent.Binary -> callbacks.onBinary(event.bytes)
                is WsDecodedEvent.Ping -> {
                    callbacks.onPing(event.payload)
                    if (options.autoPong && state == WsReadyState.OPEN) {
                        pong(event.payload)
                    }
                }
                is WsDecodedEvent.Pong -> {
                    cancelPingTimeoutTimer()
                    callbacks.onPong(event.payload)
                }
                is WsDecodedEvent.Close -> {
                    handleRemoteCloseFrame(event.code, event.reason)
                }
            }
        }
    }

    private fun handleRemoteCloseFrame(code: Int, reason: String) {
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
        val sock = socket
        socket = null
        deflate?.close()
        deflate = null
        if (sock != null) {
            sock.flush().finallyDo {
                sock.destroy()
            }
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
        callbacks.onError(ex)
        state = WsReadyState.CLOSED
        val sock = socket
        socket = null
        deflate?.close()
        deflate = null
        sock?.destroy()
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
            WsFrameEncoder.encodeClose(code = null, reason = "", masked = true)
        } else {
            val truncatedReason = truncateUtf8(reason, 123)
            WsFrameEncoder.encodeClose(code = safeCode, reason = truncatedReason, masked = true)
        }
        socket?.write(KNodeBuffer.wrap(bytes))
    }

    private fun onSocketTerminated() {
        cancelHandshakeTimer()
        cancelCloseTimer()
        stopKeepaliveTimers()
        if (!handshakeCompleted && state == WsReadyState.CONNECTING) {
            failBeforeOpen(
                WsException(
                    message = "WebSocket connection closed before handshake completed",
                    closeCode = WsCloseCode.ABNORMAL_CLOSURE.code,
                    code = "ERR_WS_HANDSHAKE_ABORTED"
                )
            )
            return
        }
        if (state != WsReadyState.CLOSED) {
            state = WsReadyState.CLOSED
            socket = null
            deflate?.close()
            deflate = null
            val wasClean = closeFrameSent && closeFrameReceived
            val code = if (closeFrameReceived) closedCloseCode else WsCloseCode.ABNORMAL_CLOSURE.code
            val reason = if (closeFrameReceived) closedCloseReason else ""
            emitClosedOnce(code, reason, wasClean = wasClean)
            closeResolvers?.resolve(Unit)
        }
    }

    private fun failBeforeOpen(error: Throwable) {
        cancelHandshakeTimer()
        cancelCloseTimer()
        stopKeepaliveTimers()
        if (state == WsReadyState.CLOSED) return
        state = WsReadyState.CLOSED
        val oldSock = socket
        socket = null
        deflate?.close()
        deflate = null
        oldSock?.destroy()
        callbacks.onError(error)
        emitClosedOnce(WsCloseCode.ABNORMAL_CLOSURE.code, error.message ?: "", wasClean = false)
        closeResolvers?.resolve(Unit)
    }

    private fun emitClosedOnce(code: Int, reason: String, wasClean: Boolean) {
        if (closeEventEmitted) return
        closeEventEmitted = true
        callbacks.onClose(code, reason, wasClean)
    }

    private fun startHandshakeTimer() {
        cancelHandshakeTimer()
        val ms = options.handshakeTimeoutMs
        if (ms <= 0L) return
        handshakeTimer = loop.setTimeout(ms) {
            if (!handshakeCompleted && state == WsReadyState.CONNECTING) {
                failBeforeOpen(
                    WsException(
                        message = "WebSocket opening handshake timed out after ${ms}ms",
                        code = "ERR_WS_HANDSHAKE_TIMEOUT"
                    )
                )
            }
        }
    }

    private fun cancelHandshakeTimer() {
        handshakeTimer?.cancel()
        handshakeTimer = null
    }

    private fun startCloseTimer(code: Int, reason: String) {
        cancelCloseTimer()
        val ms = options.closeTimeoutMs
        if (ms <= 0L) return
        closeTimer = loop.setTimeout(ms) {
            if (state != WsReadyState.CLOSED) {
                state = WsReadyState.CLOSED
                val sock = socket
                socket = null
                deflate?.close()
                deflate = null
                sock?.destroy()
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
        pingTimer = loop.setInterval(intervalMs) {
            if (state != WsReadyState.OPEN) {
                stopKeepaliveTimers()
                return@setInterval
            }
            ping(ByteArray(0))
            if (options.pingTimeoutMs > 0L && pingTimeoutTimer == null) {
                pingTimeoutTimer = loop.setTimeout(options.pingTimeoutMs) {
                    pingTimeoutTimer = null
                    if (state == WsReadyState.OPEN) {
                        val err = WsException(
                            message = "WebSocket ping timeout after ${options.pingTimeoutMs}ms",
                            closeCode = WsCloseCode.ABNORMAL_CLOSURE.code,
                            code = "ERR_WS_PING_TIMEOUT"
                        )
                        callbacks.onError(err)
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

    private fun parseHttpResponseHead(headText: String): Pair<Int, Map<String, String>> {
        val lines = headText.replace("\r\n", "\n").split('\n')
        if (lines.isEmpty()) {
            throw WsException("Empty HTTP handshake response", code = "ERR_WS_INVALID_HTTP_RESPONSE")
        }
        val statusLine = lines[0].trim()
        val parts = statusLine.split(' ', limit = 3)
        if (parts.size < 2 || !parts[0].startsWith("HTTP/1.", ignoreCase = true)) {
            throw WsException(
                message = "Malformed HTTP status line in WebSocket handshake: '$statusLine'",
                code = "ERR_WS_INVALID_HTTP_RESPONSE"
            )
        }
        val code = parts[1].toIntOrNull()
            ?: throw WsException(
                message = "Invalid HTTP status code in WebSocket handshake: '$statusLine'",
                code = "ERR_WS_INVALID_HTTP_RESPONSE"
            )
        val headers = LinkedHashMap<String, String>()
        for (i in 1 until lines.size) {
            val line = lines[i]
            if (line.isEmpty()) continue
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val key = line.substring(0, colon).trim().lowercase()
            val value = line.substring(colon + 1).trim()
            val existing = headers[key]
            headers[key] = if (existing == null) value else "$existing, $value"
        }
        return code to headers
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
        private const val CR: Byte = 13
        private const val LF: Byte = 10
        private const val MAX_HTTP_HEADER_BYTES = 65_536
        private val REDIRECT_STATUS_CODES = setOf(301, 302, 303, 307, 308)
    }
}
