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
import kotlin.js.JsAny

internal class NodeJsHttpIncomingMessageAdapter(
    raw: JsAny
) : NodeJsReadableAdapter(raw), KNodeHttpIncomingMessage {
    override val httpVersion: String
        get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(rawStream, "httpVersion")) ?: "1.1"

    override val headers: Map<String, String>
        get() = NodeJsHelpers.toKotlinStringMap(NodeJsModuleBridge.getProp(rawStream, "headers"))

    override val rawHeaders: List<String>
        get() = NodeJsHelpers.toKotlinStringList(NodeJsModuleBridge.getProp(rawStream, "rawHeaders"))

    override val method: String?
        get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(rawStream, "method"))

    override val url: String?
        get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(rawStream, "url"))

    override val statusCode: Int?
        get() = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(rawStream, "statusCode"))

    override val statusMessage: String?
        get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(rawStream, "statusMessage"))

    override val complete: Boolean
        get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(rawStream, "complete")) ?: false
}

internal class NodeJsHttpServerResponseAdapter(
    raw: JsAny
) : NodeJsWritableAdapter(raw), KNodeHttpServerResponse {
    override var statusCode: Int
        get() = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(rawStream, "statusCode")) ?: 200
        set(value) { NodeJsModuleBridge.setProp(rawStream, "statusCode", NodeJsModuleBridge.fromInt(value)) }

    override var statusMessage: String
        get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(rawStream, "statusMessage")) ?: ""
        set(value) { NodeJsModuleBridge.setProp(rawStream, "statusMessage", NodeJsModuleBridge.fromString(value)) }

    override val headersSent: Boolean
        get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(rawStream, "headersSent")) ?: false

    override fun setHeader(name: String, value: String) {
        NodeJsModuleBridge.call2(rawStream, "setHeader", NodeJsModuleBridge.fromString(name), NodeJsModuleBridge.fromString(value))
    }

    override fun getHeader(name: String): String? =
        NodeJsModuleBridge.asString(NodeJsModuleBridge.call1(rawStream, "getHeader", NodeJsModuleBridge.fromString(name)))

    override fun removeHeader(name: String) {
        NodeJsModuleBridge.call1(rawStream, "removeHeader", NodeJsModuleBridge.fromString(name))
    }

    override fun writeHead(statusCode: Int, statusMessage: String?, headers: Map<String, String>) {
        val jsHeaders = NodeJsHelpers.toJsStringMap(headers)
        if (statusMessage != null) {
            NodeJsModuleBridge.call3(
                rawStream,
                "writeHead",
                NodeJsModuleBridge.fromInt(statusCode),
                NodeJsModuleBridge.fromString(statusMessage),
                jsHeaders
            )
        } else {
            NodeJsModuleBridge.call2(
                rawStream,
                "writeHead",
                NodeJsModuleBridge.fromInt(statusCode),
                jsHeaders
            )
        }
    }
}

internal class NodeJsHttpClientRequestAdapter(
    raw: JsAny
) : NodeJsWritableAdapter(raw), KNodeHttpClientRequest {
    override fun setHeader(name: String, value: String) {
        NodeJsModuleBridge.call2(rawStream, "setHeader", NodeJsModuleBridge.fromString(name), NodeJsModuleBridge.fromString(value))
    }

    override fun getHeader(name: String): String? =
        NodeJsModuleBridge.asString(NodeJsModuleBridge.call1(rawStream, "getHeader", NodeJsModuleBridge.fromString(name)))

    override fun removeHeader(name: String) {
        NodeJsModuleBridge.call1(rawStream, "removeHeader", NodeJsModuleBridge.fromString(name))
    }

    override fun setTimeout(timeoutMs: Long, callback: (() -> Unit)?) {
        if (callback != null) {
            NodeJsModuleBridge.call2(
                rawStream,
                "setTimeout",
                NodeJsModuleBridge.fromDouble(timeoutMs.toDouble()),
                NodeJsModuleBridge.fn0(callback)
            )
        } else {
            NodeJsModuleBridge.call1(rawStream, "setTimeout", NodeJsModuleBridge.fromDouble(timeoutMs.toDouble()))
        }
    }

    override fun abort() {
        NodeJsModuleBridge.call0(rawStream, "destroy")
    }

    override fun onResponse(listener: (KNodeHttpIncomingMessage) -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(
            rawStream,
            "response",
            NodeJsModuleBridge.fn1 { msg -> listener(NodeJsHttpIncomingMessageAdapter(msg!!)) }
        )

    override fun onTimeout(listener: () -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(rawStream, "timeout", NodeJsModuleBridge.fn0(listener))
}

internal class NodeJsHttpServerAdapter(
    private val rawServer: JsAny
) : KNodeHttpServer {
    private var disposedFlag = false

    override val listening: Boolean
        get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(rawServer, "listening")) ?: false

    override val isDisposed: Boolean
        get() = disposedFlag

    override fun listen(options: KNodeNetListenOptions, listeningListener: (() -> Unit)?): KNodeHttpServer {
        val opts = NodeJsModuleBridge.newObject()
        if (options.path != null) {
            NodeJsModuleBridge.setProp(opts, "path", NodeJsModuleBridge.fromString(options.path!!))
        } else {
            NodeJsModuleBridge.setProp(opts, "port", NodeJsModuleBridge.fromInt(options.port))
            options.host?.let { NodeJsModuleBridge.setProp(opts, "host", NodeJsModuleBridge.fromString(it)) }
        }
        NodeJsModuleBridge.setProp(opts, "backlog", NodeJsModuleBridge.fromInt(options.backlog))
        NodeJsModuleBridge.setProp(opts, "exclusive", NodeJsModuleBridge.fromBoolean(options.exclusive))
        NodeJsModuleBridge.setProp(opts, "ipv6Only", NodeJsModuleBridge.fromBoolean(options.ipv6Only))
        val (jsSig, _) = NodeJsHelpers.attachAbortSignal(options.signal) {}
        if (jsSig != null) NodeJsModuleBridge.setProp(opts, "signal", jsSig)
        if (listeningListener != null) {
            NodeJsModuleBridge.call2(rawServer, "listen", opts, NodeJsModuleBridge.fn0(listeningListener))
        } else {
            NodeJsModuleBridge.call1(rawServer, "listen", opts)
        }
        return this
    }

    override fun listen(port: Int, host: String, listeningListener: (() -> Unit)?): KNodeHttpServer =
        listen(KNodeNetListenOptions(port = port, host = host), listeningListener)

    override fun close(): KNodePromise<Unit> {
        disposedFlag = true
        return NodeJsModuleBridge.callbackPromise(
            invoke = { cb -> NodeJsModuleBridge.call1(rawServer, "close", cb) },
            mapper = { Unit }
        )
    }

    override fun address(): KNodeSocketAddress? =
        NodeJsHelpers.mapSocketAddress(NodeJsModuleBridge.call0(rawServer, "address"))

    override fun onRequest(listener: (KNodeHttpIncomingMessage, KNodeHttpServerResponse) -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(
            rawServer,
            "request",
            NodeJsModuleBridge.fn2 { req, res ->
                listener(NodeJsHttpIncomingMessageAdapter(req!!), NodeJsHttpServerResponseAdapter(res!!))
            }
        )

    override fun onListening(listener: () -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(rawServer, "listening", NodeJsModuleBridge.fn0(listener))

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(
            rawServer,
            "error",
            NodeJsModuleBridge.fn1 { err -> listener(NodeJsModuleBridge.mapJsFailure(err)) }
        )

    override fun onClose(listener: () -> Unit): KNodeDisposable =
        NodeJsHelpers.emitterListenerDisposable(rawServer, "close", NodeJsModuleBridge.fn0(listener))

    override fun dispose() {
        if (!disposedFlag) {
            disposedFlag = true
            NodeJsModuleBridge.call0(rawServer, "close")
        }
    }

    companion object {
        fun buildHttpServerOptions(options: KNodeHttpServerOptions): JsAny {
            val opts = NodeJsModuleBridge.newObject()
            NodeJsModuleBridge.setProp(opts, "keepAliveTimeout", NodeJsModuleBridge.fromDouble(options.keepAliveTimeoutMs.toDouble()))
            NodeJsModuleBridge.setProp(opts, "headersTimeout", NodeJsModuleBridge.fromDouble(options.headersTimeoutMs.toDouble()))
            NodeJsModuleBridge.setProp(opts, "requestTimeout", NodeJsModuleBridge.fromDouble(options.requestTimeoutMs.toDouble()))
            NodeJsModuleBridge.setProp(opts, "maxHeaderSize", NodeJsModuleBridge.fromInt(options.maxHeaderSize))
            return opts
        }

        fun buildHttpRequestOptions(options: KNodeHttpRequestOptions): JsAny {
            val opts = NodeJsModuleBridge.newObject()
            NodeJsModuleBridge.setProp(opts, "method", NodeJsModuleBridge.fromString(options.method))
            options.host?.let { NodeJsModuleBridge.setProp(opts, "host", NodeJsModuleBridge.fromString(it)) }
            options.hostname?.let { NodeJsModuleBridge.setProp(opts, "hostname", NodeJsModuleBridge.fromString(it)) }
            options.port?.let { NodeJsModuleBridge.setProp(opts, "port", NodeJsModuleBridge.fromInt(it)) }
            options.path?.let { NodeJsModuleBridge.setProp(opts, "path", NodeJsModuleBridge.fromString(it)) }
            if (options.headers.isNotEmpty()) {
                NodeJsModuleBridge.setProp(opts, "headers", NodeJsHelpers.toJsStringMap(options.headers))
            }
            options.timeoutMs?.let { NodeJsModuleBridge.setProp(opts, "timeout", NodeJsModuleBridge.fromDouble(it.toDouble())) }
            val (jsSig, _) = NodeJsHelpers.attachAbortSignal(options.signal) {}
            if (jsSig != null) NodeJsModuleBridge.setProp(opts, "signal", jsSig)
            return opts
        }
    }
}
