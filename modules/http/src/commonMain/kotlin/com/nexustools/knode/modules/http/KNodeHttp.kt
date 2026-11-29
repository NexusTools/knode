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

/**
 * Built-in `node:http` module providing HTTP/1.1 client requests, persistent keep-alive
 * servers, chunked transfer encoding, and pluggable transport adapters.
 */
object KNodeHttp : KNodeHttpModule {
    private val delegate: KNodeHttpModule by lazy { createPlatformHttpModule() }

    internal fun isNativeBackend(): Boolean = delegate is BasePlatformHttpModule

    override val methods: List<String>
        get() = delegate.methods

    override val statusCodes: Map<Int, String>
        get() = delegate.statusCodes

    override fun createServer(
        options: KNodeHttpServerOptions,
        requestListener: ((KNodeHttpIncomingMessage, KNodeHttpServerResponse) -> Unit)?
    ): KNodeHttpServer = delegate.createServer(options, requestListener)

    override fun request(
        url: String,
        options: KNodeHttpRequestOptions,
        callback: ((KNodeHttpIncomingMessage) -> Unit)?
    ): KNodeHttpClientRequest = delegate.request(url, options, callback)

    override fun get(
        url: String,
        options: KNodeHttpRequestOptions,
        callback: ((KNodeHttpIncomingMessage) -> Unit)?
    ): KNodeHttpClientRequest = delegate.get(url, options, callback)

    fun createTransportServer(
        transportServer: KNodeNetServer,
        options: KNodeHttpServerOptions = KNodeHttpServerOptions(),
        requestListener: ((KNodeHttpIncomingMessage, KNodeHttpServerResponse) -> Unit)? = null
    ): KNodeHttpServer {
        val base = delegate as? BasePlatformHttpModule
            ?: return delegate.createServer(options, requestListener)
        return base.createTransportServer(transportServer, options, requestListener)
    }

    fun sendTransportRequest(
        url: String,
        options: KNodeHttpRequestOptions = KNodeHttpRequestOptions(),
        defaultPort: Int = 80,
        socketOpener: (host: String, port: Int) -> KNodeNetSocket,
        callback: ((KNodeHttpIncomingMessage) -> Unit)? = null
    ): KNodeHttpClientRequest {
        val base = delegate as? BasePlatformHttpModule
            ?: return delegate.request(url, options, callback)
        return base.sendTransportRequest(url, options, defaultPort, socketOpener, callback)
    }
}
