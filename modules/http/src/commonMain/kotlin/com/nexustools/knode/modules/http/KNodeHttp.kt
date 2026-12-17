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
expect object KNodeHttp : KNodeHttpModule {
    internal fun isNativeBackend(): Boolean

    fun createTransportServer(
        transportServer: KNodeNetServer,
        options: KNodeHttpServerOptions = KNodeHttpServerOptions(),
        requestListener: ((KNodeHttpIncomingMessage, KNodeHttpServerResponse) -> Unit)? = null
    ): KNodeHttpServer

    fun sendTransportRequest(
        url: String,
        options: KNodeHttpRequestOptions = KNodeHttpRequestOptions(),
        defaultPort: Int = 80,
        socketOpener: (host: String, port: Int) -> KNodeNetSocket,
        callback: ((KNodeHttpIncomingMessage) -> Unit)? = null
    ): KNodeHttpClientRequest
}
