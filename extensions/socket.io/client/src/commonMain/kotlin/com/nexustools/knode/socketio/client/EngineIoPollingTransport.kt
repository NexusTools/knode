package com.nexustools.knode.socketio.client

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeHttpRequestOptions
import com.nexustools.knode.model.KNodeHttpsRequestOptions
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.modules.http.KNodeHttp
import com.nexustools.knode.modules.https.KNodeHttps
import com.nexustools.knode.modules.url.URL
import com.nexustools.knode.socketio.common.EioCodec
import com.nexustools.knode.socketio.common.EioPacket
import com.nexustools.knode.socketio.common.SioException

/**
 * Engine.IO v4 HTTP/HTTPS long-polling transport using `\x1e` batch framing and `b<base64>` binary packets.
 */
internal class EngineIoPollingTransport(
    private val baseHttpUrl: String,
    private val isSecure: Boolean,
    private val queryParams: Map<String, String>,
    private val headers: Map<String, String>,
    private val tlsOptions: KNodeTlsConnectOptions?,
    private val requestTimeoutMs: Long,
    private val loop: KNodeEventLoop,
    private val callbacks: EngineIoTransportCallbacks
) : EngineIoTransport {
    override val name: String = "polling"

    private var sid: String? = null
    private var closed = false
    private var paused = false
    private var pollingInFlight = false
    private var postInFlight = false
    private var pauseCallback: (() -> Unit)? = null
    private val pendingOutgoing = ArrayDeque<EioPacket>()
    private var seqCounter = 0L

    override val writable: Boolean
        get() = !closed && !paused && !postInFlight

    fun updateSid(newSid: String) {
        sid = newSid
    }

    override fun open() {
        if (closed) return
        pollOnce()
    }

    override fun send(packets: List<EioPacket>) {
        if (closed || paused || packets.isEmpty()) return
        for (pkt in packets) {
            pendingOutgoing.addLast(pkt)
        }
        flushNextPost()
    }

    override fun pause(onPaused: () -> Unit) {
        paused = true
        if (!pollingInFlight && !postInFlight) {
            onPaused()
            return
        }
        pauseCallback = onPaused
    }

    override fun close() {
        if (closed) return
        closed = true
        pendingOutgoing.clear()
        pauseCallback = null
        callbacks.onClose("transport close")
    }

    private fun checkPausedComplete() {
        val cb = pauseCallback
        if (paused && cb != null && !pollingInFlight && !postInFlight) {
            pauseCallback = null
            cb()
        }
    }

    private fun pollOnce() {
        if (closed || paused || pollingInFlight) {
            checkPausedComplete()
            return
        }
        pollingInFlight = true
        val pollUrl = buildTransportUrl()
        val reqHeaders = LinkedHashMap<String, String>(headers)
        reqHeaders["Accept"] = "*/*"

        executeHttpRequest(method = "GET", requestUrl = pollUrl, reqHeaders = reqHeaders, body = null) { status, bodyBytes, err ->
            pollingInFlight = false
            if (closed) return@executeHttpRequest
            if (err != null) {
                if (paused) {
                    checkPausedComplete()
                } else {
                    closed = true
                    callbacks.onError(err)
                    callbacks.onClose("poll error", err)
                }
                return@executeHttpRequest
            }
            if (status !in 200..299) {
                val httpErr = SioException(
                    message = "Engine.IO polling GET failed with HTTP status $status",
                    code = "ERR_EIO_POLL_HTTP_STATUS"
                )
                closed = true
                callbacks.onError(httpErr)
                callbacks.onClose("poll status $status", httpErr)
                return@executeHttpRequest
            }
            val text = bodyBytes.decodeToString()
            if (text.isNotEmpty()) {
                val decoded = try {
                    EioCodec.decodePayload(text)
                } catch (t: Throwable) {
                    closed = true
                    callbacks.onError(t)
                    callbacks.onClose("poll decode error", t)
                    return@executeHttpRequest
                }
                for (pkt in decoded) {
                    if (closed) break
                    callbacks.onPacket(pkt)
                }
            }
            if (paused) {
                checkPausedComplete()
            } else if (!closed) {
                loop.nextTick {
                    pollOnce()
                }
            }
        }
    }

    private fun flushNextPost() {
        if (closed || paused || postInFlight || pendingOutgoing.isEmpty()) {
            checkPausedComplete()
            return
        }
        val batch = ArrayList<EioPacket>(pendingOutgoing.size)
        while (pendingOutgoing.isNotEmpty()) {
            batch.add(pendingOutgoing.removeFirst())
        }
        val encoded = EioCodec.encodePayload(batch)
        val bodyBytes = encoded.encodeToByteArray()

        postInFlight = true
        val postUrl = buildTransportUrl()
        val reqHeaders = LinkedHashMap<String, String>(headers)
        reqHeaders["Content-Type"] = "text/plain; charset=utf-8"
        reqHeaders["Content-Length"] = bodyBytes.size.toString()

        executeHttpRequest(method = "POST", requestUrl = postUrl, reqHeaders = reqHeaders, body = bodyBytes) { status, _, err ->
            postInFlight = false
            if (closed) return@executeHttpRequest
            if (err != null) {
                closed = true
                callbacks.onError(err)
                callbacks.onClose("post error", err)
                return@executeHttpRequest
            }
            if (status !in 200..299) {
                val httpErr = SioException(
                    message = "Engine.IO polling POST failed with HTTP status $status",
                    code = "ERR_EIO_POST_HTTP_STATUS"
                )
                closed = true
                callbacks.onError(httpErr)
                callbacks.onClose("post status $status", httpErr)
                return@executeHttpRequest
            }
            if (paused) {
                checkPausedComplete()
            } else if (pendingOutgoing.isNotEmpty()) {
                flushNextPost()
            } else {
                callbacks.onDrain()
            }
        }
    }

    private fun executeHttpRequest(
        method: String,
        requestUrl: String,
        reqHeaders: Map<String, String>,
        body: ByteArray?,
        onComplete: (status: Int, responseBytes: ByteArray, error: Throwable?) -> Unit
    ) {
        val parsed = URL(requestUrl)
        val rawHost = parsed.hostname
        val connectHost = if (rawHost.startsWith("[") && rawHost.endsWith("]")) {
            rawHost.substring(1, rawHost.length - 1)
        } else {
            rawHost
        }
        val port = parsed.port.toIntOrNull() ?: if (isSecure) 443 else 80
        val pathWithQuery = (parsed.pathname.ifEmpty { "/" }) + parsed.search

        val httpOpts = KNodeHttpRequestOptions(
            method = method,
            host = connectHost,
            hostname = connectHost,
            port = port,
            path = pathWithQuery,
            headers = reqHeaders,
            timeoutMs = requestTimeoutMs.takeIf { it > 0L }
        )

        var done = false
        fun finish(status: Int, bytes: ByteArray, err: Throwable?) {
            if (done) return
            done = true
            onComplete(status, bytes, err)
        }

        val req = if (isSecure) {
            val baseTls = tlsOptions ?: KNodeTlsConnectOptions()
            val resolvedTls = baseTls.copy(
                host = connectHost,
                port = port,
                servername = baseTls.servername?.takeIf { it.isNotEmpty() && it != "127.0.0.1" } ?: connectHost
            )
            KNodeHttps.request(
                url = requestUrl,
                options = KNodeHttpsRequestOptions(http = httpOpts, tls = resolvedTls),
                callback = null
            )
        } else {
            KNodeHttp.request(
                url = requestUrl,
                options = httpOpts,
                callback = null
            )
        }

        req.onError { err ->
            finish(0, ByteArray(0), err)
        }
        req.onTimeout {
            req.abort()
            finish(0, ByteArray(0), SioException("Engine.IO HTTP $method timed out", code = "ERR_EIO_POLL_TIMEOUT"))
        }
        req.onResponse { res ->
            val statusCode = res.statusCode ?: 200
            res.onError { err ->
                finish(statusCode, ByteArray(0), err)
            }
            res.readAll().then(
                onFulfilled = { buf ->
                    finish(statusCode, buf.toByteArray(), null)
                },
                onRejected = { err ->
                    finish(statusCode, ByteArray(0), err)
                }
            )
        }

        if (body != null && body.isNotEmpty()) {
            req.end(KNodeBuffer.wrap(body))
        } else {
            req.end()
        }
    }

    private fun buildTransportUrl(): String {
        val urlObj = URL(baseHttpUrl)
        for ((k, v) in queryParams) {
            urlObj.searchParams.set(k, v)
        }
        urlObj.searchParams.set("EIO", EioCodec.PROTOCOL_VERSION.toString())
        urlObj.searchParams.set("transport", "polling")
        val currentSid = sid
        if (currentSid != null) {
            urlObj.searchParams.set("sid", currentSid)
        }
        urlObj.searchParams.set("t", "kn-${++seqCounter}")
        return urlObj.href
    }
}
