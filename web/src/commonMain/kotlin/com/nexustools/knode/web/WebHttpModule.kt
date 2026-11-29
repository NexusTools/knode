package com.nexustools.knode.web

import com.nexustools.knode.api.KNodeFetchResponse
import com.nexustools.knode.api.KNodeHttpClientRequest
import com.nexustools.knode.api.KNodeHttpIncomingMessage
import com.nexustools.knode.api.KNodeHttpModule
import com.nexustools.knode.api.KNodeHttpServer
import com.nexustools.knode.api.KNodeHttpServerResponse
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.model.KNodeHttpRequestOptions
import com.nexustools.knode.model.KNodeHttpServerOptions
import com.nexustools.knode.promise.KNodePromise

/**
 * Browser HTTP client over `globalThis.fetch`; `createServer()` honestly throws [KNodeUnsupportedCapabilityException].
 */
class WebHttpModule : KNodeHttpModule {
    override val methods: List<String> = listOf(
        "DELETE", "GET", "HEAD", "OPTIONS", "PATCH", "POST", "PUT", "TRACE"
    )

    override val statusCodes: Map<Int, String> = mapOf(
        200 to "OK",
        201 to "Created",
        204 to "No Content",
        301 to "Moved Permanently",
        302 to "Found",
        304 to "Not Modified",
        400 to "Bad Request",
        401 to "Unauthorized",
        403 to "Forbidden",
        404 to "Not Found",
        500 to "Internal Server Error",
        502 to "Bad Gateway",
        503 to "Service Unavailable"
    )

    override fun createServer(
        options: KNodeHttpServerOptions,
        requestListener: ((KNodeHttpIncomingMessage, KNodeHttpServerResponse) -> Unit)?
    ): KNodeHttpServer = throw KNodeUnsupportedCapabilityException(
        capability = "http.createServer",
        message = "Listening HTTP servers cannot be bound inside browser environments"
    )

    override fun request(
        url: String,
        options: KNodeHttpRequestOptions,
        callback: ((KNodeHttpIncomingMessage) -> Unit)?
    ): KNodeHttpClientRequest {
        val resolvedUrl = resolveTargetUrl(url, options, defaultScheme = "http")
        return FetchHttpClientRequest(resolvedUrl, options, callback)
    }

    override fun get(
        url: String,
        options: KNodeHttpRequestOptions,
        callback: ((KNodeHttpIncomingMessage) -> Unit)?
    ): KNodeHttpClientRequest {
        val req = request(url, options.copy(method = "GET"), callback)
        req.end()
        return req
    }

    internal fun resolveTargetUrl(
        url: String,
        options: KNodeHttpRequestOptions,
        defaultScheme: String
    ): String {
        if (url.startsWith("http://") || url.startsWith("https://")) return url
        val host = options.hostname ?: options.host ?: "localhost"
        val portPart = options.port?.let { ":$it" } ?: ""
        val pathPart = options.path ?: if (url.startsWith("/")) url else "/$url"
        return "$defaultScheme://$host$portPart$pathPart"
    }

    internal class FetchHttpClientRequest(
        private val url: String,
        private val options: KNodeHttpRequestOptions,
        initialCallback: ((KNodeHttpIncomingMessage) -> Unit)?
    ) : KNodeHttpClientRequest {
        private val headers = linkedMapOf<String, String>().apply { putAll(options.headers) }
        private val bodyChunks = mutableListOf<KNodeBuffer>()
        private val responseListeners = mutableListOf<(KNodeHttpIncomingMessage) -> Unit>()
        private val timeoutListeners = mutableListOf<() -> Unit>()
        private val drainListeners = mutableListOf<() -> Unit>()
        private val finishListeners = mutableListOf<() -> Unit>()
        private val errorListeners = mutableListOf<(Throwable) -> Unit>()
        private val closeListeners = mutableListOf<() -> Unit>()
        private val abortController = KNodeAbortController()
        private var finishedFlag = false
        private var disposedFlag = false
        private var totalWritten = 0L
        private var timeoutMs: Long? = options.timeoutMs

        init {
            if (initialCallback != null) responseListeners.add(initialCallback)
            options.signal?.addAbortListener { err -> abortController.abort(err) }
        }

        override val isWritable: Boolean get() = !finishedFlag && !disposedFlag
        override val isFinished: Boolean get() = finishedFlag
        override val bytesWritten: Long get() = totalWritten
        override var highWaterMark: Int = 16384
        override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
        override val isDisposed: Boolean get() = disposedFlag

        override fun setHeader(name: String, value: String) {
            headers[name] = value
        }

        override fun getHeader(name: String): String? =
            headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

        override fun removeHeader(name: String) {
            val iter = headers.keys.iterator()
            while (iter.hasNext()) {
                if (iter.next().equals(name, ignoreCase = true)) iter.remove()
            }
        }

        override fun setTimeout(timeoutMs: Long, callback: (() -> Unit)?) {
            this.timeoutMs = timeoutMs
            if (callback != null) timeoutListeners.add(callback)
        }

        override fun abort() {
            disposedFlag = true
            abortController.abort()
            for (l in closeListeners.toList()) l()
        }

        override fun onResponse(listener: (KNodeHttpIncomingMessage) -> Unit): KNodeDisposable {
            responseListeners.add(listener)
            return disp(responseListeners, listener)
        }

        override fun onTimeout(listener: () -> Unit): KNodeDisposable {
            timeoutListeners.add(listener)
            return disp(timeoutListeners, listener)
        }

        override fun write(buffer: KNodeBuffer): Boolean {
            if (buffer.length > 0) {
                totalWritten += buffer.length
                bodyChunks.add(buffer)
            }
            return true
        }

        override fun flush(): KNodePromise<Unit> {
            for (l in drainListeners.toList()) l()
            return KNodePromise.resolve(Unit)
        }

        override fun end(finalBuffer: KNodeBuffer?): KNodePromise<Unit> {
            if (finalBuffer != null && finalBuffer.length > 0) write(finalBuffer)
            if (finishedFlag) return KNodePromise.resolve(Unit)
            finishedFlag = true
            for (l in finishListeners.toList()) l()

            val payload = if (bodyChunks.isEmpty() || options.method.equals("GET", ignoreCase = true) || options.method.equals("HEAD", ignoreCase = true)) {
                null
            } else {
                KNodeBuffer.concat(bodyChunks)
            }
            val timeoutHandle = timeoutMs?.takeIf { it > 0L }?.let { ms ->
                KNodeEventLoop.current().setTimeout(ms) {
                    for (l in timeoutListeners.toList()) l()
                    abortController.abort()
                }
            }
            val resolvers = KNodePromise.withResolvers<Unit>(WebHelpers.activeEventLoop())
            WebFetchModule().fetch(
                url = url,
                init = KNodeFetchRequestInit(
                    method = options.method,
                    headers = headers,
                    body = payload,
                    signal = abortController.signal
                )
            ).then(
                onFulfilled = { resp ->
                    timeoutHandle?.cancel()
                    val msg = FetchHttpIncomingMessage(resp)
                    for (l in responseListeners.toList()) l(msg)
                    resolvers.resolve(Unit)
                },
                onRejected = { err ->
                    timeoutHandle?.cancel()
                    for (l in errorListeners.toList()) l(err)
                    resolvers.reject(err)
                }
            )
            return resolvers.promise
        }

        override fun onDrain(listener: () -> Unit): KNodeDisposable {
            drainListeners.add(listener)
            return disp(drainListeners, listener)
        }

        override fun onFinish(listener: () -> Unit): KNodeDisposable {
            finishListeners.add(listener)
            return disp(finishListeners, listener)
        }

        override fun onError(listener: (Throwable) -> Unit): KNodeDisposable {
            errorListeners.add(listener)
            return disp(errorListeners, listener)
        }

        override fun onClose(listener: () -> Unit): KNodeDisposable {
            closeListeners.add(listener)
            return disp(closeListeners, listener)
        }

        override fun close(): KNodePromise<Unit> {
            abort()
            return KNodePromise.resolve(Unit)
        }

        override fun dispose() {
            abort()
        }

        private fun <T> disp(list: MutableList<T>, item: T): KNodeDisposable = object : KNodeDisposable {
            override var isDisposed: Boolean = false
            override fun dispose() {
                if (!isDisposed) {
                    isDisposed = true
                    list.remove(item)
                }
            }
        }
    }

    private class FetchHttpIncomingMessage(
        response: KNodeFetchResponse
    ) : KNodeHttpIncomingMessage {
        private val delegate: KNodeReadable = response.body ?: WebMemoryReadable(KNodeBuffer.EMPTY)
        override val httpVersion: String = "1.1"
        override val headers: Map<String, String> = buildMap {
            for ((k, v) in response.headers.entries()) put(k.lowercase(), v)
        }
        override val rawHeaders: List<String> = buildList {
            for ((k, v) in response.headers.entries()) {
                add(k); add(v)
            }
        }
        override val method: String? = null
        override val url: String? = response.url
        override val statusCode: Int = response.status
        override val statusMessage: String = response.statusText
        override val complete: Boolean get() = delegate.isEnded
        override val isReadable: Boolean get() = delegate.isReadable
        override val isPaused: Boolean get() = delegate.isPaused
        override val isEnded: Boolean get() = delegate.isEnded
        override val bytesRead: Long get() = delegate.bytesRead
        override var byteOrder: KNodeByteOrder
            get() = delegate.byteOrder
            set(value) { delegate.byteOrder = value }
        override val isDisposed: Boolean get() = delegate.isDisposed

        override fun read(maxBytes: Int): KNodePromise<KNodeBuffer?> = delegate.read(maxBytes)
        override fun readAll(): KNodePromise<KNodeBuffer> = delegate.readAll()
        override fun pause(): KNodeReadable { delegate.pause(); return this }
        override fun resume(): KNodeReadable { delegate.resume(); return this }
        override fun unshift(buffer: KNodeBuffer) = delegate.unshift(buffer)
        override fun pipe(destination: KNodeWritable, endDestination: Boolean): KNodePromise<Long> =
            delegate.pipe(destination, endDestination)
        override fun onData(listener: (KNodeBuffer) -> Unit): KNodeDisposable = delegate.onData(listener)
        override fun onEnd(listener: () -> Unit): KNodeDisposable = delegate.onEnd(listener)
        override fun onError(listener: (Throwable) -> Unit): KNodeDisposable = delegate.onError(listener)
        override fun onClose(listener: () -> Unit): KNodeDisposable = delegate.onClose(listener)
        override fun close(): KNodePromise<Unit> = delegate.close()
        override fun dispose() = delegate.dispose()
    }
}
