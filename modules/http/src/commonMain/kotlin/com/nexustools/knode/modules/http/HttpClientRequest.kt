package com.nexustools.knode.modules.http

import com.nexustools.knode.api.KNodeHttpClientRequest
import com.nexustools.knode.api.KNodeHttpIncomingMessage
import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.model.KNodeHttpRequestOptions
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.modules.stream.Writable
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Node.js-compatible [KNodeHttpClientRequest] managing outbound HTTP/1.x request framing,
 * response parsing, abort signal cancellation, and request timeouts.
 */
open class HttpClientRequest internal constructor(
    private val wireBridge: Http1WireBridge,
    private val method: String,
    private val targetPath: String,
    private val hostHeader: String,
    private val requestOptions: KNodeHttpRequestOptions,
    private val socketOpener: () -> KNodeNetSocket
) : Writable(KNodeStreamOptions(autoDestroy = false)), KNodeHttpClientRequest {
    private val lock = KNodePlatformLock()
    private val loop = KNodeEventLoop.current()
    private val headerMap = LinkedHashMap<String, Pair<String, String>>()
    private var headersSentFlag = false
    private var chunkedMode = false
    private var abortedFlag = false
    private var finishedResponse = false
    private var activeSocket: KNodeNetSocket? = null
    private var parser: Http1ParserHandle? = null
    private var currentResponse: HttpIncomingMessage? = null
    private var timeoutTimer: KNodeTimerHandle? = null
    private var abortDisposable: KNodeDisposable? = null

    init {
        for ((k, v) in requestOptions.headers) {
            headerMap[k.lowercase()] = k to v
        }
        if (!headerMap.containsKey("host")) {
            headerMap["host"] = "Host" to hostHeader
        }
        if (!headerMap.containsKey("connection")) {
            headerMap["connection"] = "Connection" to "close"
        }
        requestOptions.timeoutMs?.let { ms ->
            if (ms > 0L) setTimeout(ms)
        }
        requestOptions.signal?.let { sig ->
            if (sig.aborted) {
                abortedFlag = true
                loop.nextTick {
                    val err = sig.reason ?: KNodeException("The operation was aborted", code = "ABORT_ERR")
                    destroy(err)
                }
            } else {
                abortDisposable = sig.addAbortListener { abort() }
            }
        }
    }

    override fun setHeader(name: String, value: String) {
        lock.withLock {
            if (headersSentFlag) {
                throw KNodeException("Cannot set header '$name' after headers are sent", code = "ERR_HTTP_HEADERS_SENT")
            }
            headerMap[name.lowercase()] = name to value
        }
    }

    override fun getHeader(name: String): String? =
        lock.withLock { headerMap[name.lowercase()]?.second }

    override fun removeHeader(name: String) {
        lock.withLock {
            if (headersSentFlag) {
                throw KNodeException("Cannot remove header '$name' after headers are sent", code = "ERR_HTTP_HEADERS_SENT")
            }
            headerMap.remove(name.lowercase())
        }
    }

    override fun setTimeout(timeoutMs: Long, callback: (() -> Unit)?): Unit {
        if (callback != null) onTimeout(callback)
        val prev = lock.withLock {
            val old = timeoutTimer
            timeoutTimer = null
            old
        }
        prev?.cancel()
        if (timeoutMs <= 0L) return
        val timer = loop.setTimeout(timeoutMs) {
            emit("timeout")
        }
        timer.unref()
        lock.withLock { timeoutTimer = timer }
    }

    override fun abort() {
        val (alreadyAborted, resources) = lock.withLock {
            if (abortedFlag) {
                true to null
            } else {
                abortedFlag = true
                val s = activeSocket
                activeSocket = null
                val t = timeoutTimer
                timeoutTimer = null
                val a = abortDisposable
                abortDisposable = null
                val r = currentResponse
                false to listOf(s, t, a, r)
            }
        }
        if (alreadyAborted || resources == null) return
        val sock = resources[0] as? KNodeNetSocket
        val timer = resources[1] as? KNodeTimerHandle
        val abortDisp = resources[2] as? KNodeDisposable
        val resp = resources[3] as? HttpIncomingMessage
        timer?.cancel()
        abortDisp?.dispose()
        val err = requestOptions.signal?.reason ?: KNodeException("The operation was aborted", code = "ABORT_ERR")
        failResponseSafely(resp, err)
        sock?.destroy(err)
        destroy(err)
    }

    override fun onResponse(listener: (KNodeHttpIncomingMessage) -> Unit): KNodeDisposable =
        subscribe("response", KNodeEventListener { args ->
            val msg = args.firstOrNull() as? KNodeHttpIncomingMessage ?: return@KNodeEventListener
            listener(msg)
        })

    override fun onTimeout(listener: () -> Unit): KNodeDisposable =
        subscribe("timeout", KNodeEventListener { listener() })

    override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> {
        if (lock.withLock { abortedFlag }) {
            return KNodePromise.reject(KNodeException("Request aborted", code = "ECONNRESET"), loop)
        }
        val raw = chunk.toByteArray()
        val sock = ensureSocketConnected()
        val headBytes = lock.withLock {
            if (!headersSentFlag) buildRequestHeadLocked(expectBody = true) else null
        }
        val bodyBytes = lock.withLock {
            if (raw.isEmpty()) ByteArray(0)
            else if (chunkedMode) wireBridge.serializeChunk(raw)
            else raw
        }
        val combined = when {
            headBytes != null && bodyBytes.isNotEmpty() -> headBytes + bodyBytes
            headBytes != null -> headBytes
            bodyBytes.isNotEmpty() -> bodyBytes
            else -> return KNodePromise.resolve(Unit, loop)
        }
        val (wroteWithoutBackpressure, rejectedPromise) = writeSocketOrMapHangup(
            sock,
            KNodeBuffer.wrap(combined),
            loop
        )
        if (rejectedPromise != null) {
            return rejectedPromise
        }
        return if (wroteWithoutBackpressure) KNodePromise.resolve(Unit, loop) else sock.flush()
    }

    override fun finalWrite(): KNodePromise<Unit> {
        if (lock.withLock { abortedFlag }) {
            return KNodePromise.resolve(Unit, loop)
        }
        val sock = ensureSocketConnected()
        val headBytes = lock.withLock {
            if (!headersSentFlag) buildRequestHeadLocked(expectBody = false) else null
        }
        val tailBytes = lock.withLock {
            if (chunkedMode) wireBridge.serializeFinalChunk() else ByteArray(0)
        }
        val payload = when {
            headBytes != null && tailBytes.isNotEmpty() -> headBytes + tailBytes
            headBytes != null -> headBytes
            tailBytes.isNotEmpty() -> tailBytes
            else -> ByteArray(0)
        }
        if (payload.isNotEmpty()) {
            val (_, rejectedPromise) = writeSocketOrMapHangup(
                sock,
                KNodeBuffer.wrap(payload),
                loop
            )
            if (rejectedPromise != null) {
                return rejectedPromise
            }
        }
        return sock.flush()
    }

    private fun writeSocketOrMapHangup(
        sock: KNodeNetSocket,
        data: KNodeBuffer,
        loop: KNodeEventLoop
    ): Pair<Boolean, KNodePromise<Unit>?> = try {
        sock.write(data) to null
    } catch (err: KNodeException) {
        val isPeerClosure = err.code == "ERR_STREAM_DESTROYED" || err.code == "ERR_SOCKET_CLOSED"
        if (isPeerClosure && lock.withLock { !abortedFlag && currentResponse == null }) {
            false to KNodePromise.reject(
                KNodeException("Socket hang up before HTTP response headers were received", err, code = "ECONNRESET"),
                loop
            )
        } else {
            throw err
        }
    }

    private fun isChunkedTransferEncoding(value: String?): Boolean =
        value?.split(',')?.lastOrNull()?.trim()?.equals("chunked", ignoreCase = true) == true

    private fun buildRequestHeadLocked(expectBody: Boolean): ByteArray {
        headersSentFlag = true
        val hasContentLength = headerMap.containsKey("content-length")
        val hasTransferEncoding = headerMap.containsKey("transfer-encoding")
        if (hasTransferEncoding) {
            if (isChunkedTransferEncoding(headerMap["transfer-encoding"]?.second)) {
                chunkedMode = true
                headerMap.remove("content-length")
            }
        } else if (expectBody && !hasContentLength) {
            chunkedMode = true
            headerMap["transfer-encoding"] = "Transfer-Encoding" to "chunked"
        }
        return wireBridge.serializeRequest(method, targetPath, headerMap.values.toList())
    }

    private fun ensureSocketConnected(): KNodeNetSocket {
        lock.withLock { activeSocket }?.let { return it }
        val sock = try {
            socketOpener()
        } catch (err: Throwable) {
            emit("error", err)
            throw err
        }
        val respParser = wireBridge.createParser(responseMode = true, maxHeaderBytes = 65536)
        lock.withLock {
            activeSocket = sock
            parser = respParser
        }
        sock.onData { buf ->
            val events = try {
                respParser.feed(buf.toByteArray())
            } catch (err: Throwable) {
                cleanupResources()
                failResponseSafely(lock.withLock { currentResponse }, err)
                emit("error", err)
                sock.destroy(err)
                return@onData
            }
            dispatchParseEvents(events, sock)
        }
        sock.onEnd {
            var parseErr: Throwable? = null
            val tailEvents = try {
                respParser.finishOnEof()
            } catch (err: Throwable) {
                parseErr = err
                emptyList()
            }
            if (tailEvents.isNotEmpty()) {
                dispatchParseEvents(tailEvents, sock)
            }
            val (resp, done, aborted) = lock.withLock {
                Triple(currentResponse, finishedResponse, abortedFlag)
            }
            if (parseErr != null) {
                cleanupResources()
                failResponseSafely(resp, parseErr)
                emit("error", parseErr)
                return@onEnd
            }
            if (resp == null && !done && !aborted) {
                cleanupResources()
                emit("error", KNodeException("Socket hang up before HTTP response headers were received", code = "ECONNRESET"))
                return@onEnd
            }
            if (resp != null && !resp.complete) {
                resp.markComplete()
            }
            cleanupResources()
        }
        sock.onError { err ->
            val resp = lock.withLock { currentResponse }
            cleanupResources()
            failResponseSafely(resp, err)
            emit("error", err)
        }
        return sock
    }

    private fun dispatchParseEvents(events: List<Http1ParseSignal>, sock: KNodeNetSocket) {
        for (ev in events) {
            when (ev) {
                is Http1ParseSignal.ResponseHead -> {
                    if (ev.statusCode in 100..199 && ev.statusCode != 101) {
                        emit("information", ev.statusCode, ev.statusMessage)
                        continue
                    }
                    val msg = HttpIncomingMessage(
                        httpVersion = ev.httpVersion,
                        headerPairs = ev.headers,
                        method = null,
                        url = null,
                        statusCode = ev.statusCode,
                        statusMessage = ev.statusMessage
                    )
                    lock.withLock { currentResponse = msg }
                    emit("response", msg)
                }
                is Http1ParseSignal.BodyChunk -> {
                    lock.withLock { currentResponse }?.pushBodyChunk(ev.data)
                }
                is Http1ParseSignal.Trailers -> {
                    lock.withLock { currentResponse }?.appendHeaderPairs(ev.headers)
                }
                Http1ParseSignal.MessageComplete -> {
                    val alreadyDone = lock.withLock {
                        val prev = finishedResponse
                        finishedResponse = true
                        prev
                    }
                    if (!alreadyDone) {
                        lock.withLock { currentResponse }?.markComplete()
                        cleanupResources()
                        sock.unref()
                        sock.end().catchError { /* Transport may already be closed after response completion */ }
                    }
                }
                is Http1ParseSignal.RequestHead -> Unit
            }
        }
    }

    private fun failResponseSafely(resp: HttpIncomingMessage?, err: Throwable) {
        if (resp != null && !resp.complete) {
            resp.failFromTransport(err)
        }
    }

    private fun cleanupResources() {
        val (timer, abortDisp) = lock.withLock {
            val t = timeoutTimer
            timeoutTimer = null
            val a = abortDisposable
            abortDisposable = null
            t to a
        }
        timer?.cancel()
        abortDisp?.dispose()
    }
}
