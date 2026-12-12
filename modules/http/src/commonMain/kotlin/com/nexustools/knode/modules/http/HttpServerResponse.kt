package com.nexustools.knode.modules.http

import com.nexustools.knode.api.KNodeHttpServerResponse
import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.modules.stream.Writable
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Node.js-compatible [KNodeHttpServerResponse] formatting HTTP/1.x status lines,
 * headers, and automatic chunked or content-length framing over [KNodeNetSocket].
 */
open class HttpServerResponse internal constructor(
    private val socket: KNodeNetSocket,
    private val wireBridge: Http1WireBridge,
    private val requestMethod: String,
    private val closeAfterResponse: Boolean,
    private val onFinishComplete: (closeConnection: Boolean) -> Unit
) : Writable(KNodeStreamOptions(autoDestroy = false)), KNodeHttpServerResponse {
    private val lock = KNodePlatformLock()
    private val headerMap = LinkedHashMap<String, Pair<String, String>>()
    private var statusCodeValue = 200
    private var statusMessageValue = "OK"
    private var headersSentFlag = false
    private var chunkedMode = false
    private var bodylessMode = false
    private var wireCompleteFlag = false

    internal val isWireComplete: Boolean
        get() = lock.withLock { wireCompleteFlag }

    override var statusCode: Int
        get() = lock.withLock { statusCodeValue }
        set(value) {
            lock.withLock {
                if (headersSentFlag) {
                    throw KNodeException("Cannot set statusCode after headers are sent", code = "ERR_HTTP_HEADERS_SENT")
                }
                statusCodeValue = value
                if (statusMessageValue == "OK" || HttpConstants.STATUS_CODES.containsValue(statusMessageValue)) {
                    statusMessageValue = HttpConstants.STATUS_CODES[value] ?: "OK"
                }
            }
        }

    override var statusMessage: String
        get() = lock.withLock { statusMessageValue }
        set(value) {
            lock.withLock {
                if (headersSentFlag) {
                    throw KNodeException("Cannot set statusMessage after headers are sent", code = "ERR_HTTP_HEADERS_SENT")
                }
                statusMessageValue = value
            }
        }

    override val headersSent: Boolean
        get() = lock.withLock { headersSentFlag }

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

    override fun writeHead(statusCode: Int, statusMessage: String?, headers: Map<String, String>) {
        lock.withLock {
            if (headersSentFlag) {
                throw KNodeException("Cannot call writeHead after headers are sent", code = "ERR_HTTP_HEADERS_SENT")
            }
            statusCodeValue = statusCode
            statusMessageValue = statusMessage ?: HttpConstants.STATUS_CODES[statusCode] ?: "OK"
            for ((k, v) in headers) {
                headerMap[k.lowercase()] = k to v
            }
        }
    }

    override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> {
        val loop = KNodeEventLoop.current()
        if (socket.destroyed || socket.isDisposed) {
            dispose()
            return KNodePromise.reject(KNodeException("Socket closed", code = "ERR_STREAM_DESTROYED"), loop)
        }
        val raw = chunk.toByteArray()
        val headBytes = lock.withLock {
            if (!headersSentFlag) buildHeadBytesLocked() else null
        }
        val bodyBytes = lock.withLock {
            if (bodylessMode || raw.isEmpty()) ByteArray(0)
            else if (chunkedMode) wireBridge.serializeChunk(raw)
            else raw
        }
        val combined = when {
            headBytes != null && bodyBytes.isNotEmpty() -> headBytes + bodyBytes
            headBytes != null -> headBytes
            bodyBytes.isNotEmpty() -> bodyBytes
            else -> return KNodePromise.resolve(Unit, loop)
        }
        val drainedImmediately = try {
            socket.write(KNodeBuffer.wrap(combined))
        } catch (err: Throwable) {
            dispose()
            return KNodePromise.reject(err, loop)
        }
        if (drainedImmediately) {
            return KNodePromise.resolve(Unit, loop)
        }
        return socket.flush().then {
            if (socket.destroyed || socket.isDisposed) {
                dispose()
                throw KNodeException("Socket closed before drain", code = "ERR_STREAM_DESTROYED")
            }
        }
    }

    override fun finalWrite(): KNodePromise<Unit> {
        val loop = KNodeEventLoop.current()
        if (socket.destroyed || socket.isDisposed) {
            dispose()
            return KNodePromise.resolve(Unit, loop)
        }
        val headBytes = lock.withLock {
            if (!headersSentFlag) buildHeadBytesLocked() else null
        }
        val tailBytes = lock.withLock {
            if (!bodylessMode && chunkedMode) wireBridge.serializeFinalChunk() else ByteArray(0)
        }
        val finalPayload = when {
            headBytes != null && tailBytes.isNotEmpty() -> headBytes + tailBytes
            headBytes != null -> headBytes
            tailBytes.isNotEmpty() -> tailBytes
            else -> ByteArray(0)
        }
        if (finalPayload.isNotEmpty()) {
            try {
                socket.write(KNodeBuffer.wrap(finalPayload))
            } catch (err: Throwable) {
                dispose()
                return KNodePromise.reject(err, loop)
            }
        }
        lock.withLock { wireCompleteFlag = true }
        return socket.flush().catchError {
            // Peer may close the TCP socket immediately after receiving the final response bytes.
        }.then {
            onFinishComplete(shouldCloseAfterResponse())
        }
    }

    private fun shouldCloseAfterResponse(): Boolean {
        val connVal = lock.withLock { headerMap["connection"]?.second }
        return closeAfterResponse || connVal.equals("close", ignoreCase = true)
    }

    private fun isChunkedTransferEncoding(value: String?): Boolean =
        value?.split(',')?.lastOrNull()?.trim()?.equals("chunked", ignoreCase = true) == true

    private fun buildHeadBytesLocked(): ByteArray {
        headersSentFlag = true
        val code = statusCodeValue
        bodylessMode = (code in 100..199) || code == 204 || code == 304 ||
            requestMethod.equals("HEAD", ignoreCase = true)
        val hasContentLength = headerMap.containsKey("content-length")
        val hasTransferEncoding = headerMap.containsKey("transfer-encoding")
        if (!bodylessMode) {
            if (hasTransferEncoding) {
                if (isChunkedTransferEncoding(headerMap["transfer-encoding"]?.second)) {
                    chunkedMode = true
                    headerMap.remove("content-length")
                }
            } else if (!hasContentLength) {
                chunkedMode = true
                headerMap["transfer-encoding"] = "Transfer-Encoding" to "chunked"
            }
        }
        if (closeAfterResponse && !headerMap.containsKey("connection")) {
            headerMap["connection"] = "Connection" to "close"
        }
        val list = headerMap.values.toList()
        return wireBridge.serializeResponse(code, statusMessageValue, list)
    }
}
