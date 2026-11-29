@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeHttp2ClientSession
import com.nexustools.knode.api.KNodeHttp2Module
import com.nexustools.knode.api.KNodeHttp2Server
import com.nexustools.knode.api.KNodeHttp2ServerStream
import com.nexustools.knode.api.KNodeHttp2Session
import com.nexustools.knode.api.KNodeHttp2Stream
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeHttp2Constants
import com.nexustools.knode.model.KNodeHttp2ServerOptions
import com.nexustools.knode.model.KNodeHttp2SessionOptions
import com.nexustools.knode.model.KNodeHttp2Settings
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js `node:http2`.
 */
class NodeJsHttp2Module : KNodeHttp2Module {
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:http2")
    }

    override val constants: KNodeHttp2Constants
        get() = KNodeHttp2Constants

    override fun connect(
        authority: String,
        options: KNodeHttp2SessionOptions,
        listener: ((KNodeHttp2ClientSession) -> Unit)?
    ): KNodeHttp2ClientSession {
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "settings", toJsSettings(options.settings))
        NodeJsModuleBridge.setProp(opts, "maxDeflateDynamicTableSize", NodeJsModuleBridge.fromInt(options.maxDeflateDynamicTableSize))
        NodeJsModuleBridge.setProp(opts, "maxSessionMemory", NodeJsModuleBridge.fromInt(options.maxSessionMemory))
        options.tls?.let { tls ->
            if (tls.ca.isNotEmpty()) {
                val arr = NodeJsModuleBridge.newArray()
                for (c in tls.ca) NodeJsModuleBridge.arrayPush(arr, NodeJsModuleBridge.toUint8Array(c))
                NodeJsModuleBridge.setProp(opts, "ca", arr)
            }
            NodeJsModuleBridge.setProp(opts, "rejectUnauthorized", NodeJsModuleBridge.fromBoolean(tls.rejectUnauthorized))
            tls.servername?.let { NodeJsModuleBridge.setProp(opts, "servername", NodeJsModuleBridge.fromString(it)) }
        }
        lateinit var wrapper: NativeHttp2ClientSession
        val rawSession = if (listener != null) {
            NodeJsModuleBridge.call3(
                rawModule,
                "connect",
                NodeJsModuleBridge.fromString(authority),
                opts,
                NodeJsModuleBridge.fn0 { listener(wrapper) }
            )!!
        } else {
            NodeJsModuleBridge.call2(rawModule, "connect", NodeJsModuleBridge.fromString(authority), opts)!!
        }
        wrapper = NativeHttp2ClientSession(rawSession)
        return wrapper
    }

    override fun createServer(
        options: KNodeHttp2ServerOptions,
        onRequestHandler: ((KNodeHttp2ServerStream, Map<String, String>) -> Unit)?
    ): KNodeHttp2Server {
        val opts = buildServerOptions(options)
        val rawServer = if (onRequestHandler != null) {
            NodeJsModuleBridge.call2(
                rawModule,
                "createServer",
                opts,
                NodeJsModuleBridge.fn2 { stream, headers ->
                    onRequestHandler(NativeHttp2ServerStream(stream!!), NodeJsHelpers.toKotlinStringMap(headers))
                }
            )!!
        } else {
            NodeJsModuleBridge.call1(rawModule, "createServer", opts)!!
        }
        return NativeHttp2Server(rawServer)
    }

    override fun createSecureServer(
        options: KNodeHttp2ServerOptions,
        onRequestHandler: ((KNodeHttp2ServerStream, Map<String, String>) -> Unit)?
    ): KNodeHttp2Server {
        val opts = buildServerOptions(options)
        val rawServer = if (onRequestHandler != null) {
            NodeJsModuleBridge.call2(
                rawModule,
                "createSecureServer",
                opts,
                NodeJsModuleBridge.fn2 { stream, headers ->
                    onRequestHandler(NativeHttp2ServerStream(stream!!), NodeJsHelpers.toKotlinStringMap(headers))
                }
            )!!
        } else {
            NodeJsModuleBridge.call1(rawModule, "createSecureServer", opts)!!
        }
        return NativeHttp2Server(rawServer)
    }

    private fun buildServerOptions(options: KNodeHttp2ServerOptions): JsAny {
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "settings", toJsSettings(options.settings))
        NodeJsModuleBridge.setProp(opts, "allowHTTP1", NodeJsModuleBridge.fromBoolean(options.allowHTTP1))
        options.tls?.let { tls ->
            tls.key?.let { NodeJsModuleBridge.setProp(opts, "key", NodeJsModuleBridge.toUint8Array(it)) }
            tls.cert?.let { NodeJsModuleBridge.setProp(opts, "cert", NodeJsModuleBridge.toUint8Array(it)) }
            if (tls.ca.isNotEmpty()) {
                val arr = NodeJsModuleBridge.newArray()
                for (c in tls.ca) NodeJsModuleBridge.arrayPush(arr, NodeJsModuleBridge.toUint8Array(c))
                NodeJsModuleBridge.setProp(opts, "ca", arr)
            }
            tls.pfx?.let { NodeJsModuleBridge.setProp(opts, "pfx", NodeJsModuleBridge.toUint8Array(it)) }
            tls.passphrase?.let { NodeJsModuleBridge.setProp(opts, "passphrase", NodeJsModuleBridge.fromString(it)) }
        }
        return opts
    }

    private fun toJsSettings(s: KNodeHttp2Settings): JsAny {
        val obj = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(obj, "headerTableSize", NodeJsModuleBridge.fromInt(s.headerTableSize))
        NodeJsModuleBridge.setProp(obj, "enablePush", NodeJsModuleBridge.fromBoolean(s.enablePush))
        NodeJsModuleBridge.setProp(obj, "initialWindowSize", NodeJsModuleBridge.fromInt(s.initialWindowSize))
        NodeJsModuleBridge.setProp(obj, "maxFrameSize", NodeJsModuleBridge.fromInt(s.maxFrameSize))
        NodeJsModuleBridge.setProp(obj, "maxConcurrentStreams", NodeJsModuleBridge.fromInt(s.maxConcurrentStreams))
        NodeJsModuleBridge.setProp(obj, "maxHeaderListSize", NodeJsModuleBridge.fromInt(s.maxHeaderListSize))
        NodeJsModuleBridge.setProp(obj, "enableConnectProtocol", NodeJsModuleBridge.fromBoolean(s.enableConnectProtocol))
        return obj
    }

    private fun fromJsSettings(raw: JsAny?): KNodeHttp2Settings {
        if (raw == null || NodeJsModuleBridge.isNullOrUndefined(raw)) return KNodeHttp2Settings()
        return KNodeHttp2Settings(
            headerTableSize = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(raw, "headerTableSize")) ?: 4096,
            enablePush = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(raw, "enablePush")) ?: true,
            initialWindowSize = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(raw, "initialWindowSize")) ?: 65535,
            maxFrameSize = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(raw, "maxFrameSize")) ?: 16384,
            maxConcurrentStreams = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(raw, "maxConcurrentStreams")) ?: 100,
            maxHeaderListSize = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(raw, "maxHeaderListSize")) ?: 65535,
            enableConnectProtocol = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(raw, "enableConnectProtocol")) ?: false
        )
    }

    private open inner class NativeHttp2Session(protected val raw: JsAny) : KNodeHttp2Session {
        override val closed: Boolean
            get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(raw, "closed")) ?: false

        override val destroyed: Boolean
            get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(raw, "destroyed")) ?: false

        override val remoteSettings: KNodeHttp2Settings
            get() = fromJsSettings(NodeJsModuleBridge.getProp(raw, "remoteSettings"))

        override val localSettings: KNodeHttp2Settings
            get() = fromJsSettings(NodeJsModuleBridge.getProp(raw, "localSettings"))

        override val isDisposed: Boolean
            get() = destroyed

        override fun settings(settings: KNodeHttp2Settings) {
            NodeJsModuleBridge.call1(raw, "settings", toJsSettings(settings))
        }

        override fun ping(): KNodePromise<Long> =
            NodeJsModuleBridge.callbackPromise(
                invoke = { cb -> NodeJsModuleBridge.call1(raw, "ping", cb) },
                mapper = { NodeJsModuleBridge.asDouble(it)?.toLong() ?: 0L }
            )

        override fun goaway(code: Int, lastStreamId: Int) {
            NodeJsModuleBridge.call2(raw, "goaway", NodeJsModuleBridge.fromInt(code), NodeJsModuleBridge.fromInt(lastStreamId))
        }

        override fun close(): KNodePromise<Unit> {
            val resolvers = KNodePromise.withResolvers<Unit>(NodeJsHelpers.activeEventLoop())
            NodeJsModuleBridge.call1(raw, "close", NodeJsModuleBridge.fn0 { resolvers.resolve(Unit) })
            return resolvers.promise
        }

        override fun destroy(error: Throwable?, code: Int) {
            if (error != null) {
                NodeJsModuleBridge.call2(raw, "destroy", NodeJsModuleBridge.toJsError(error), NodeJsModuleBridge.fromInt(code))
            } else {
                NodeJsModuleBridge.call2(raw, "destroy", null, NodeJsModuleBridge.fromInt(code))
            }
        }

        override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(
                raw,
                "error",
                NodeJsModuleBridge.fn1 { err -> listener(NodeJsModuleBridge.mapJsFailure(err)) }
            )

        override fun onClose(listener: () -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(raw, "close", NodeJsModuleBridge.fn0(listener))

        override fun dispose() {
            if (!destroyed) destroy()
        }
    }

    private inner class NativeHttp2ClientSession(raw: JsAny) : NativeHttp2Session(raw), KNodeHttp2ClientSession {
        override fun request(headers: Map<String, String>, endStream: Boolean): KNodeHttp2Stream {
            val opts = NodeJsModuleBridge.newObject()
            NodeJsModuleBridge.setProp(opts, "endStream", NodeJsModuleBridge.fromBoolean(endStream))
            val stream = NodeJsModuleBridge.call2(raw, "request", NodeJsHelpers.toJsStringMap(headers), opts)!!
            return NativeHttp2Stream(stream)
        }
    }

    private open inner class NativeHttp2Stream(raw: JsAny) : NodeJsDuplexAdapter(raw), KNodeHttp2Stream {
        override val streamId: Int
            get() = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(rawStream, "id")) ?: 0

        override val closed: Boolean
            get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(rawStream, "closed")) ?: false

        override val destroyed: Boolean
            get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(rawStream, "destroyed")) ?: false

        override fun sendTrailers(headers: Map<String, String>) {
            NodeJsModuleBridge.call1(rawStream, "sendTrailers", NodeJsHelpers.toJsStringMap(headers))
        }

        override fun closeStream(code: Int): KNodePromise<Unit> {
            val resolvers = KNodePromise.withResolvers<Unit>(NodeJsHelpers.activeEventLoop())
            NodeJsModuleBridge.call2(
                rawStream,
                "close",
                NodeJsModuleBridge.fromInt(code),
                NodeJsModuleBridge.fn0 { resolvers.resolve(Unit) }
            )
            return resolvers.promise
        }

        override fun onResponseHeaders(listener: (headers: Map<String, String>, flags: Int) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(
                rawStream,
                "response",
                NodeJsModuleBridge.fn2 { h, f ->
                    listener(NodeJsHelpers.toKotlinStringMap(h), NodeJsModuleBridge.asInt(f) ?: 0)
                }
            )

        override fun onTrailers(listener: (headers: Map<String, String>) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(
                rawStream,
                "trailers",
                NodeJsModuleBridge.fn1 { h -> listener(NodeJsHelpers.toKotlinStringMap(h)) }
            )
    }

    private inner class NativeHttp2ServerStream(raw: JsAny) : NativeHttp2Stream(raw), KNodeHttp2ServerStream {
        override fun respond(headers: Map<String, String>, endStream: Boolean) {
            val opts = NodeJsModuleBridge.newObject()
            NodeJsModuleBridge.setProp(opts, "endStream", NodeJsModuleBridge.fromBoolean(endStream))
            NodeJsModuleBridge.call2(rawStream, "respond", NodeJsHelpers.toJsStringMap(headers), opts)
        }

        override fun pushStream(headers: Map<String, String>): KNodePromise<KNodeHttp2ServerStream> =
            NodeJsModuleBridge.callbackPromise(
                invoke = { cb ->
                    NodeJsModuleBridge.call2(rawStream, "pushStream", NodeJsHelpers.toJsStringMap(headers), cb)
                },
                mapper = { NativeHttp2ServerStream(it!!) }
            )
    }

    private inner class NativeHttp2Server(private val raw: JsAny) : KNodeHttp2Server {
        private var disposedFlag = false

        override val listening: Boolean
            get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(raw, "listening")) ?: false

        override val isDisposed: Boolean
            get() = disposedFlag

        override fun listen(options: KNodeNetListenOptions, listeningListener: (() -> Unit)?): KNodeHttp2Server {
            val opts = NodeJsModuleBridge.newObject()
            if (options.path != null) {
                NodeJsModuleBridge.setProp(opts, "path", NodeJsModuleBridge.fromString(options.path!!))
            } else {
                NodeJsModuleBridge.setProp(opts, "port", NodeJsModuleBridge.fromInt(options.port))
                options.host?.let { NodeJsModuleBridge.setProp(opts, "host", NodeJsModuleBridge.fromString(it)) }
            }
            NodeJsModuleBridge.setProp(opts, "backlog", NodeJsModuleBridge.fromInt(options.backlog))
            if (listeningListener != null) {
                NodeJsModuleBridge.call2(raw, "listen", opts, NodeJsModuleBridge.fn0(listeningListener))
            } else {
                NodeJsModuleBridge.call1(raw, "listen", opts)
            }
            return this
        }

        override fun listen(port: Int, host: String, listeningListener: (() -> Unit)?): KNodeHttp2Server =
            listen(KNodeNetListenOptions(port = port, host = host), listeningListener)

        override fun close(): KNodePromise<Unit> {
            disposedFlag = true
            val resolvers = KNodePromise.withResolvers<Unit>(NodeJsHelpers.activeEventLoop())
            NodeJsModuleBridge.call1(raw, "close", NodeJsModuleBridge.fn0 { resolvers.resolve(Unit) })
            return resolvers.promise
        }

        override fun address(): KNodeSocketAddress? =
            NodeJsHelpers.mapSocketAddress(NodeJsModuleBridge.call0(raw, "address"))

        override fun onStream(listener: (KNodeHttp2ServerStream, Map<String, String>) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(
                raw,
                "stream",
                NodeJsModuleBridge.fn2 { stream, headers ->
                    listener(NativeHttp2ServerStream(stream!!), NodeJsHelpers.toKotlinStringMap(headers))
                }
            )

        override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(
                raw,
                "error",
                NodeJsModuleBridge.fn1 { err -> listener(NodeJsModuleBridge.mapJsFailure(err)) }
            )

        override fun onClose(listener: () -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(raw, "close", NodeJsModuleBridge.fn0(listener))

        override fun dispose() {
            if (!disposedFlag) {
                disposedFlag = true
                NodeJsModuleBridge.call0(raw, "close")
            }
        }
    }
}
