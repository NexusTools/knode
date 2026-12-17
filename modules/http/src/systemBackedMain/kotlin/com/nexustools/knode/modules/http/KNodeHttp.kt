package com.nexustools.knode.modules.http

import com.nexustools.knode.api.KNodeHttpClientRequest
import com.nexustools.knode.api.KNodeHttpIncomingMessage
import com.nexustools.knode.api.KNodeHttpModule
import com.nexustools.knode.api.KNodeHttpServer
import com.nexustools.knode.api.KNodeHttpServerResponse
import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.model.KNodeHttpRequestOptions
import com.nexustools.knode.model.KNodeHttpServerOptions
import com.nexustools.knode.modules.net.KNodeNet

/**
 * Built-in `node:http` module backed by [SystemHttp1WireBridge] and [KNodeNet].
 */
actual object KNodeHttp : KNodeHttpModule {
    private val wireBridge = SystemHttp1WireBridge()

    internal actual fun isNativeBackend(): Boolean = true

    override val methods: List<String>
        get() = HttpConstants.METHODS

    override val statusCodes: Map<Int, String>
        get() = HttpConstants.STATUS_CODES

    override fun createServer(
        options: KNodeHttpServerOptions,
        requestListener: ((KNodeHttpIncomingMessage, KNodeHttpServerResponse) -> Unit)?
    ): KNodeHttpServer = createTransportServer(KNodeNet.createServer(), options, requestListener)

    actual fun createTransportServer(
        transportServer: KNodeNetServer,
        options: KNodeHttpServerOptions,
        requestListener: ((KNodeHttpIncomingMessage, KNodeHttpServerResponse) -> Unit)?
    ): KNodeHttpServer {
        val server = HttpServer(transportServer, wireBridge, options)
        if (requestListener != null) {
            server.onRequest(requestListener)
        }
        return server
    }

    override fun request(
        url: String,
        options: KNodeHttpRequestOptions,
        callback: ((KNodeHttpIncomingMessage) -> Unit)?
    ): KNodeHttpClientRequest = sendTransportRequest(
        url = url,
        options = options,
        defaultPort = 80,
        socketOpener = { host, port -> KNodeNet.connect(port, host) },
        callback = callback
    )

    actual fun sendTransportRequest(
        url: String,
        options: KNodeHttpRequestOptions,
        defaultPort: Int,
        socketOpener: (host: String, port: Int) -> KNodeNetSocket,
        callback: ((KNodeHttpIncomingMessage) -> Unit)?
    ): KNodeHttpClientRequest {
        val parsed = HttpUrlParser.parse(url, defaultPort = defaultPort)
        val effectiveHost = options.hostname ?: options.host ?: parsed.host
        val effectivePort = options.port ?: parsed.port
        val effectivePath = options.path ?: parsed.targetPath
        val effectiveHostHeader = if (options.host != null || options.hostname != null || options.port != null) {
            val bracketHost = if (':' in effectiveHost && !effectiveHost.startsWith("[")) "[$effectiveHost]" else effectiveHost
            if (effectivePort == defaultPort) bracketHost else "$bracketHost:$effectivePort"
        } else {
            parsed.hostHeader
        }
        val req = HttpClientRequest(
            wireBridge = wireBridge,
            method = options.method.uppercase(),
            targetPath = effectivePath,
            hostHeader = effectiveHostHeader,
            requestOptions = options,
            socketOpener = { socketOpener(effectiveHost, effectivePort) }
        )
        if (callback != null) {
            req.onResponse(callback)
        }
        return req
    }

    override fun get(
        url: String,
        options: KNodeHttpRequestOptions,
        callback: ((KNodeHttpIncomingMessage) -> Unit)?
    ): KNodeHttpClientRequest {
        val req = request(url, options.copy(method = "GET"), callback)
        req.end().then(onFulfilled = {}, onRejected = {})
        return req
    }
}
