package com.nexustools.knode.modules.https

import com.nexustools.knode.api.KNodeHttpClientRequest
import com.nexustools.knode.api.KNodeHttpIncomingMessage
import com.nexustools.knode.api.KNodeHttpServer
import com.nexustools.knode.api.KNodeHttpServerResponse
import com.nexustools.knode.api.KNodeHttpsModule
import com.nexustools.knode.model.KNodeHttpsRequestOptions
import com.nexustools.knode.model.KNodeHttpsServerOptions

/**
 * Built-in `node:https` module providing HTTP/1.1 servers and clients over `node:tls`.
 */
object KNodeHttps : KNodeHttpsModule {
    private val delegate: KNodeHttpsModule by lazy { createPlatformHttpsModule() }

    internal fun isNativeBackend(): Boolean = delegate is BasePlatformHttpsModule

    override fun createServer(
        options: KNodeHttpsServerOptions,
        requestListener: ((KNodeHttpIncomingMessage, KNodeHttpServerResponse) -> Unit)?
    ): KNodeHttpServer = delegate.createServer(options, requestListener)

    override fun request(
        url: String,
        options: KNodeHttpsRequestOptions,
        callback: ((KNodeHttpIncomingMessage) -> Unit)?
    ): KNodeHttpClientRequest = delegate.request(url, options, callback)

    override fun get(
        url: String,
        options: KNodeHttpsRequestOptions,
        callback: ((KNodeHttpIncomingMessage) -> Unit)?
    ): KNodeHttpClientRequest = delegate.get(url, options, callback)
}
