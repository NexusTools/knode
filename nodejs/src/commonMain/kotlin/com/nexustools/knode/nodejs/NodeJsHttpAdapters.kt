@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeHttpClientRequest
import com.nexustools.knode.api.KNodeHttpIncomingMessage
import com.nexustools.knode.api.KNodeHttpServer
import com.nexustools.knode.api.KNodeHttpServerResponse
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.model.KNodeHttpRequestOptions
import com.nexustools.knode.model.KNodeHttpServerOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop

internal class NodeJsHttpIncomingMessageAdapter(
    override val rawStream: NodeHttpIncomingMessageExternal
) : NodeJsReadableAdapter(rawStream), KNodeHttpIncomingMessage {
    override val httpVersion: String
        get() = rawStream.httpVersion ?: "1.1"

    override val headers: Map<String, String>
        get() = NodeJsHelpers.toKotlinStringMap(rawStream.headers)

    override val rawHeaders: List<String>
        get() = NodeJsHelpers.toKotlinStringList(rawStream.rawHeaders)

    override val method: String?
        get() = rawStream.method

    override val url: String?
        get() = rawStream.url

    override val statusCode: Int?
        get() = jsAsInt(rawStream.statusCode)

    override val statusMessage: String?
        get() = rawStream.statusMessage

    override val complete: Boolean
        get() = rawStream.complete
}

internal class NodeJsHttpServerResponseAdapter(
    override val rawStream: NodeHttpServerResponseExternal
) : NodeJsWritableAdapter(rawStream), KNodeHttpServerResponse {
    override var statusCode: Int
        get() = rawStream.statusCode
        set(value) { rawStream.statusCode = value }

    override var statusMessage: String
        get() = rawStream.statusMessage
        set(value) { rawStream.statusMessage = value }

    override val headersSent: Boolean
        get() = rawStream.headersSent

    override fun setHeader(name: String, value: String) {
        mapNodeError { rawStream.setHeader(name, value) }
    }

    override fun getHeader(name: String): String? =
        jsAsString(rawStream.getHeader(name))

    override fun removeHeader(name: String) {
        rawStream.removeHeader(name)
    }

    override fun writeHead(statusCode: Int, statusMessage: String?, headers: Map<String, String>) {
        val jsHeaders = NodeJsHelpers.toJsStringMap(headers)
        mapNodeError {
            if (statusMessage != null) {
                rawStream.writeHead(statusCode, statusMessage, jsHeaders)
            } else {
                rawStream.writeHead(statusCode, jsHeaders)
            }
        }
    }
}

internal class NodeJsHttpClientRequestAdapter(
    override val rawStream: NodeHttpClientRequestExternal
) : NodeJsWritableAdapter(rawStream), KNodeHttpClientRequest {
    override fun setHeader(name: String, value: String) {
        mapNodeError { rawStream.setHeader(name, value) }
    }

    override fun getHeader(name: String): String? =
        jsAsString(rawStream.getHeader(name))

    override fun removeHeader(name: String) {
        rawStream.removeHeader(name)
    }

    override fun setTimeout(timeoutMs: Long, callback: (() -> Unit)?) {
        if (callback != null) {
            rawStream.setTimeout(timeoutMs.toDouble(), jsFn0(callback))
        } else {
            rawStream.setTimeout(timeoutMs.toDouble())
        }
    }

    override fun abort() {
        rawStream.destroy()
    }

    override fun onResponse(listener: (KNodeHttpIncomingMessage) -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(
            rawStream,
            "response",
            jsFn1 { msg -> listener(NodeJsHttpIncomingMessageAdapter(castJsAny(msg!!))) }
        )

    override fun onTimeout(listener: () -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(rawStream, "timeout", jsFn0(listener))
}

internal class NodeJsHttpServerAdapter(
    private val rawServer: NodeHttpServerExternal
) : KNodeHttpServer {
    private var disposedFlag = false

    override val listening: Boolean
        get() = rawServer.listening

    override val isDisposed: Boolean
        get() = disposedFlag

    override fun listen(options: KNodeNetListenOptions, listeningListener: (() -> Unit)?): KNodeHttpServer {
        val opts = newJsObjectAs<NodeNetListenOptionsExternal>()
        if (options.path != null) {
            opts.path = options.path!!
        } else {
            opts.port = options.port
            options.host?.let { opts.host = it }
        }
        opts.backlog = options.backlog
        opts.exclusive = options.exclusive
        opts.ipv6Only = options.ipv6Only
        val (jsSig, _) = NodeJsHelpers.attachAbortSignal(options.signal) {}
        if (jsSig != null) opts.signal = jsSig
        mapNodeError {
            if (listeningListener != null) {
                rawServer.listen(opts, jsFn0(listeningListener))
            } else {
                rawServer.listen(opts)
            }
        }
        return this
    }

    override fun listen(port: Int, host: String, listeningListener: (() -> Unit)?): KNodeHttpServer =
        listen(KNodeNetListenOptions(port = port, host = host), listeningListener)

    override fun close(): KNodePromise<Unit> {
        disposedFlag = true
        if (!rawServer.listening) return KNodePromise.resolve(Unit)
        return jsCallbackPromise(
            invoke = { cb -> rawServer.close(cb) },
            mapper = { Unit }
        )
    }

    override fun address(): KNodeSocketAddress? =
        NodeJsHelpers.mapSocketAddress(rawServer.address())

    override fun onRequest(listener: (KNodeHttpIncomingMessage, KNodeHttpServerResponse) -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(
            rawServer,
            "request",
            jsFn2 { req, res ->
                listener(
                    NodeJsHttpIncomingMessageAdapter(castJsAny(req!!)),
                    NodeJsHttpServerResponseAdapter(castJsAny(res!!))
                )
            }
        )

    override fun onListening(listener: () -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(rawServer, "listening", jsFn0(listener))

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(
            rawServer,
            "error",
            jsFn1 { err -> listener(mapJsFailure(err)) }
        )

    override fun onClose(listener: () -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(rawServer, "close", jsFn0(listener))

    override fun dispose() {
        if (!disposedFlag) {
            disposedFlag = true
            rawServer.close()
        }
    }

    companion object {
        fun buildHttpServerOptions(options: KNodeHttpServerOptions): NodeHttpServerOptionsExternal {
            val opts = newJsObjectAs<NodeHttpServerOptionsExternal>()
            opts.keepAliveTimeout = options.keepAliveTimeoutMs.toDouble()
            opts.headersTimeout = options.headersTimeoutMs.toDouble()
            opts.requestTimeout = options.requestTimeoutMs.toDouble()
            opts.maxHeaderSize = options.maxHeaderSize
            return opts
        }

        fun buildHttpRequestOptions(options: KNodeHttpRequestOptions): NodeHttpRequestOptionsExternal {
            val opts = newJsObjectAs<NodeHttpRequestOptionsExternal>()
            opts.method = options.method
            options.host?.let { opts.host = it }
            options.hostname?.let { opts.hostname = it }
            options.port?.let { opts.port = it }
            options.path?.let { opts.path = it }
            if (options.headers.isNotEmpty()) {
                opts.headers = NodeJsHelpers.toJsStringMap(options.headers)
            }
            options.timeoutMs?.let { opts.timeout = it.toDouble() }
            val (jsSig, _) = NodeJsHelpers.attachAbortSignal(options.signal) {}
            if (jsSig != null) opts.signal = jsSig
            return opts
        }
    }
}
