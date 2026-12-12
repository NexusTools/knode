package com.nexustools.knode.modules.https

import com.nexustools.knode.api.KNodeHttpClientRequest
import com.nexustools.knode.api.KNodeHttpIncomingMessage
import com.nexustools.knode.api.KNodeHttpServer
import com.nexustools.knode.api.KNodeHttpServerResponse
import com.nexustools.knode.api.KNodeHttpsModule
import com.nexustools.knode.model.KNodeHttpsRequestOptions
import com.nexustools.knode.model.KNodeHttpsServerOptions
import com.nexustools.knode.modules.http.KNodeHttp
import com.nexustools.knode.modules.tls.KNodeTls

internal class BasePlatformHttpsModule : KNodeHttpsModule {
    override fun createServer(
        options: KNodeHttpsServerOptions,
        requestListener: ((KNodeHttpIncomingMessage, KNodeHttpServerResponse) -> Unit)?
    ): KNodeHttpServer {
        val tlsOpts = if (options.tls.alpnProtocols.isEmpty()) {
            options.tls.copy(alpnProtocols = listOf("http/1.1"))
        } else {
            options.tls
        }
        val tlsServer = KNodeTls.createServer(tlsOpts, null)
        return KNodeHttp.createTransportServer(tlsServer, options.http, requestListener)
    }

    override fun request(
        url: String,
        options: KNodeHttpsRequestOptions,
        callback: ((KNodeHttpIncomingMessage) -> Unit)?
    ): KNodeHttpClientRequest {
        return KNodeHttp.sendTransportRequest(
            url = url,
            options = options.http,
            defaultPort = 443,
            socketOpener = { host, port ->
                val effectiveSni = when {
                    options.tls.servername == null -> host
                    options.tls.servername == "127.0.0.1" && host != "127.0.0.1" -> host
                    else -> options.tls.servername
                }
                val alpn = if (options.tls.alpnProtocols.isEmpty()) listOf("http/1.1") else options.tls.alpnProtocols
                KNodeTls.connect(
                    options.tls.copy(
                        port = port,
                        host = host,
                        servername = effectiveSni,
                        alpnProtocols = alpn
                    )
                )
            },
            callback = callback
        )
    }

    override fun get(
        url: String,
        options: KNodeHttpsRequestOptions,
        callback: ((KNodeHttpIncomingMessage) -> Unit)?
    ): KNodeHttpClientRequest {
        val req = request(url, options.copy(http = options.http.copy(method = "GET")), callback)
        req.end().then(onFulfilled = {}, onRejected = {})
        return req
    }
}
