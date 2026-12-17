@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeHttp2ClientSession
import com.nexustools.knode.api.KNodeHttp2Module
import com.nexustools.knode.api.KNodeHttp2Server
import com.nexustools.knode.api.KNodeHttp2ServerStream
import com.nexustools.knode.api.KNodeHttp2Session
import com.nexustools.knode.api.KNodeHttp2Stream
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeDisposable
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
    private var cached: NodeHttp2External? = null

    private inline fun raw(): NodeHttp2External =
        cached ?: loadNodeBuiltin<NodeHttp2External>("node:http2").also { cached = it }

    override val constants: KNodeHttp2Constants
        get() = KNodeHttp2Constants

    override fun connect(
        authority: String,
        options: KNodeHttp2SessionOptions,
        listener: ((KNodeHttp2ClientSession) -> Unit)?
    ): KNodeHttp2ClientSession {
        val opts = newJsObjectAs<NodeHttp2SessionOptionsExternal>().apply {
            settings = toJsSettings(options.settings, includeEnablePush = true)
            maxDeflateDynamicTableSize = options.maxDeflateDynamicTableSize
            maxSessionMemory = options.maxSessionMemory
            options.tls?.let { tls ->
                if (tls.ca.isNotEmpty()) ca = toJsBufferArray(tls.ca)
                rejectUnauthorized = tls.rejectUnauthorized
                tls.servername?.let { servername = it }
            }
        }
        lateinit var wrapper: NativeHttp2ClientSession
        val rawSession = mapNodeError {
            if (listener != null) {
                raw().connect(authority, opts, jsFn0 { listener(wrapper) })
            } else {
                raw().connect(authority, opts)
            }
        }
        wrapper = NativeHttp2ClientSession(rawSession)
        return wrapper
    }

    override fun createServer(
        options: KNodeHttp2ServerOptions,
        onRequestHandler: ((KNodeHttp2ServerStream, Map<String, String>) -> Unit)?
    ): KNodeHttp2Server {
        val opts = buildServerOptions(options)
        val rawServer = mapNodeError { raw().createServer(opts) }
        val server = NativeHttp2Server(rawServer)
        if (onRequestHandler != null) server.onStream(onRequestHandler)
        return server
    }

    override fun createSecureServer(
        options: KNodeHttp2ServerOptions,
        onRequestHandler: ((KNodeHttp2ServerStream, Map<String, String>) -> Unit)?
    ): KNodeHttp2Server {
        val opts = buildServerOptions(options)
        val rawServer = mapNodeError { raw().createSecureServer(opts) }
        val server = NativeHttp2Server(rawServer)
        if (onRequestHandler != null) server.onStream(onRequestHandler)
        return server
    }

    private fun buildServerOptions(options: KNodeHttp2ServerOptions): NodeHttp2ServerOptionsExternal =
        newJsObjectAs<NodeHttp2ServerOptionsExternal>().apply {
            settings = toJsSettings(options.settings, includeEnablePush = false)
            allowHTTP1 = options.allowHTTP1
            options.tls?.let { tls ->
                tls.key?.let { key = kBufferToJsView(it) }
                tls.cert?.let { cert = kBufferToJsView(it) }
                if (tls.ca.isNotEmpty()) ca = toJsBufferArray(tls.ca)
                tls.pfx?.let { pfx = kBufferToJsView(it) }
                tls.passphrase?.let { passphrase = it }
            }
        }

    private fun toJsBufferArray(list: List<KNodeBuffer>): JsAny {
        val arr = newJsArray()
        for (c in list) jsArrayPush(arr, kBufferToJsView(c))
        return arr
    }

    private fun toJsSettings(s: KNodeHttp2Settings, includeEnablePush: Boolean = true): NodeHttp2SettingsExternal =
        newJsObjectAs<NodeHttp2SettingsExternal>().apply {
            headerTableSize = s.headerTableSize
            if (includeEnablePush) enablePush = s.enablePush
            initialWindowSize = s.initialWindowSize
            maxFrameSize = s.maxFrameSize
            maxConcurrentStreams = s.maxConcurrentStreams
            maxHeaderListSize = s.maxHeaderListSize
            enableConnectProtocol = s.enableConnectProtocol
        }

    private fun fromJsSettings(raw: NodeHttp2SettingsExternal?): KNodeHttp2Settings {
        if (raw == null || jsIsNullOrUndefined(raw)) return KNodeHttp2Settings()
        return KNodeHttp2Settings(
            headerTableSize = raw.headerTableSize,
            enablePush = raw.enablePush,
            initialWindowSize = raw.initialWindowSize,
            maxFrameSize = raw.maxFrameSize,
            maxConcurrentStreams = raw.maxConcurrentStreams,
            maxHeaderListSize = raw.maxHeaderListSize,
            enableConnectProtocol = raw.enableConnectProtocol
        )
    }

    private open inner class NativeHttp2Session(protected val raw: NodeHttp2SessionExternal) : KNodeHttp2Session {
        protected open val includeEnablePushInSettings: Boolean
            get() = false

        override val closed: Boolean
            get() = raw.closed

        override val destroyed: Boolean
            get() = raw.destroyed

        override val remoteSettings: KNodeHttp2Settings
            get() = fromJsSettings(raw.remoteSettings)

        override val localSettings: KNodeHttp2Settings
            get() = fromJsSettings(raw.localSettings)

        override val isDisposed: Boolean
            get() = destroyed

        override fun settings(settings: KNodeHttp2Settings) {
            raw.settings(toJsSettings(settings, includeEnablePushInSettings))
        }

        override fun ping(): KNodePromise<Long> =
            jsCallbackPromise(
                invoke = { cb -> raw.ping(cb) },
                mapper = { jsAsDouble(it)?.toLong() ?: 0L }
            )

        override fun goaway(code: Int, lastStreamId: Int) {
            raw.goaway(code, lastStreamId)
        }

        override fun close(): KNodePromise<Unit> {
            val resolvers = KNodePromise.withResolvers<Unit>(NodeJsHelpers.activeEventLoop())
            raw.close(jsFn0 { resolvers.resolve(Unit) })
            return resolvers.promise
        }

        override fun destroy(error: Throwable?, code: Int) {
            raw.destroy(error?.let { toJsError(it) }, code)
        }

        override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(raw, "error", jsFn1 { err -> listener(mapJsFailure(err)) })

        override fun onClose(listener: () -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(raw, "close", jsFn0(listener))

        override fun dispose() {
            if (!destroyed) destroy()
        }
    }

    private inner class NativeHttp2ClientSession(raw: NodeHttp2SessionExternal) :
        NativeHttp2Session(raw), KNodeHttp2ClientSession {
        override val includeEnablePushInSettings: Boolean
            get() = true

        override fun request(headers: Map<String, String>, endStream: Boolean): KNodeHttp2Stream {
            val opts = newJsObjectAs<NodeHttp2EndStreamOptionsExternal>().apply { this.endStream = endStream }
            return NativeHttp2Stream(mapNodeError { raw.request(NodeJsHelpers.toJsStringMap(headers), opts) })
        }
    }

    private open inner class NativeHttp2Stream(override val rawStream: NodeHttp2StreamExternal) :
        NodeJsDuplexAdapter(rawStream), KNodeHttp2Stream {
        override val streamId: Int
            get() = jsAsInt(rawStream.id) ?: 0

        override val closed: Boolean
            get() = rawStream.closed

        override val destroyed: Boolean
            get() = rawStream.destroyed

        override fun sendTrailers(headers: Map<String, String>) {
            mapNodeError { rawStream.sendTrailers(NodeJsHelpers.toJsStringMap(headers)) }
        }

        override fun closeStream(code: Int): KNodePromise<Unit> {
            val resolvers = KNodePromise.withResolvers<Unit>(NodeJsHelpers.activeEventLoop())
            rawStream.close(code, jsFn0 { resolvers.resolve(Unit) })
            return resolvers.promise
        }

        override fun onResponseHeaders(listener: (headers: Map<String, String>, flags: Int) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(
                rawStream,
                "response",
                jsFn2 { h, f -> listener(NodeJsHelpers.toKotlinStringMap(h), jsAsInt(f) ?: 0) }
            )

        override fun onTrailers(listener: (headers: Map<String, String>) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(
                rawStream,
                "trailers",
                jsFn1 { h -> listener(NodeJsHelpers.toKotlinStringMap(h)) }
            )
    }

    private inner class NativeHttp2ServerStream(override val rawStream: NodeHttp2StreamExternal) :
        NativeHttp2Stream(rawStream), KNodeHttp2ServerStream {
        override fun respond(headers: Map<String, String>, endStream: Boolean) {
            val opts = newJsObjectAs<NodeHttp2EndStreamOptionsExternal>().apply { this.endStream = endStream }
            mapNodeError { rawStream.respond(NodeJsHelpers.toJsStringMap(headers), opts) }
        }

        override fun pushStream(headers: Map<String, String>): KNodePromise<KNodeHttp2ServerStream> =
            jsCallbackPromise(
                invoke = { cb -> rawStream.pushStream(NodeJsHelpers.toJsStringMap(headers), cb) },
                mapper = { NativeHttp2ServerStream(castJsAny(it!!)) }
            )
    }

    private inner class NativeHttp2Server(private val raw: NodeHttp2ServerExternal) : KNodeHttp2Server {
        private var disposedFlag = false

        override val listening: Boolean
            get() = raw.listening

        override val isDisposed: Boolean
            get() = disposedFlag

        override fun listen(options: KNodeNetListenOptions, listeningListener: (() -> Unit)?): KNodeHttp2Server {
            val opts = newJsObjectAs<NodeNetListenOptionsExternal>().apply {
                if (options.path != null) {
                    path = options.path!!
                } else {
                    port = options.port
                    options.host?.let { host = it }
                }
                backlog = options.backlog
            }
            mapNodeError {
                if (listeningListener != null) {
                    raw.listen(opts, jsFn0(listeningListener))
                } else {
                    raw.listen(opts)
                }
            }
            return this
        }

        override fun listen(port: Int, host: String, listeningListener: (() -> Unit)?): KNodeHttp2Server =
            listen(KNodeNetListenOptions(port = port, host = host), listeningListener)

        override fun close(): KNodePromise<Unit> {
            disposedFlag = true
            val resolvers = KNodePromise.withResolvers<Unit>(NodeJsHelpers.activeEventLoop())
            raw.close(jsFn0 { resolvers.resolve(Unit) })
            return resolvers.promise
        }

        override fun address(): KNodeSocketAddress? =
            NodeJsHelpers.mapSocketAddress(raw.address())

        override fun onStream(listener: (KNodeHttp2ServerStream, Map<String, String>) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(
                raw,
                "stream",
                jsFn2 { stream, headers ->
                    listener(NativeHttp2ServerStream(castJsAny(stream!!)), NodeJsHelpers.toKotlinStringMap(headers))
                }
            )

        override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(raw, "error", jsFn1 { err -> listener(mapJsFailure(err)) })

        override fun onClose(listener: () -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(raw, "close", jsFn0(listener))

        override fun dispose() {
            if (!disposedFlag) {
                disposedFlag = true
                raw.close()
            }
        }
    }
}
