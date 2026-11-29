package com.nexustools.knode.web

import com.nexustools.knode.api.KNodeHttpClientRequest
import com.nexustools.knode.api.KNodeHttpIncomingMessage
import com.nexustools.knode.api.KNodeHttpServer
import com.nexustools.knode.api.KNodeHttpServerResponse
import com.nexustools.knode.api.KNodeHttpsModule
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.model.KNodeHttpsRequestOptions
import com.nexustools.knode.model.KNodeHttpsServerOptions

/**
 * Browser HTTPS client over `globalThis.fetch`; `createServer()` honestly throws [KNodeUnsupportedCapabilityException].
 */
class WebHttpsModule : KNodeHttpsModule {
    private val httpDelegate = WebHttpModule()

    override fun createServer(
        options: KNodeHttpsServerOptions,
        requestListener: ((KNodeHttpIncomingMessage, KNodeHttpServerResponse) -> Unit)?
    ): KNodeHttpServer = throw KNodeUnsupportedCapabilityException(
        capability = "https.createServer",
        message = "Listening HTTPS servers cannot be bound inside browser environments"
    )

    override fun request(
        url: String,
        options: KNodeHttpsRequestOptions,
        callback: ((KNodeHttpIncomingMessage) -> Unit)?
    ): KNodeHttpClientRequest {
        val resolved = httpDelegate.resolveTargetUrl(url, options.http, defaultScheme = "https")
        return WebHttpModule.FetchHttpClientRequest(resolved, options.http, callback)
    }

    override fun get(
        url: String,
        options: KNodeHttpsRequestOptions,
        callback: ((KNodeHttpIncomingMessage) -> Unit)?
    ): KNodeHttpClientRequest {
        val req = request(url, options.copy(http = options.http.copy(method = "GET")), callback)
        req.end()
        return req
    }
}
