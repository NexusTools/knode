package com.nexustools.knode.modules.http

import com.nexustools.knode.api.KNodeHttpClientRequest
import com.nexustools.knode.api.KNodeHttpIncomingMessage
import com.nexustools.knode.api.KNodeHttpModule
import com.nexustools.knode.api.KNodeHttpServer
import com.nexustools.knode.api.KNodeHttpServerResponse
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.model.KNodeHttpRequestOptions
import com.nexustools.knode.model.KNodeHttpServerOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

internal class JsDelegatingHttpModule : KNodeHttpModule {
    private fun target(): KNodeHttpModule {
        val loaded = KNodeModuleRegistry.getOrLoad(KNodeModuleId.HTTP)
        if (loaded === KNodeHttp || loaded === this) {
            throw KNodeModuleNotEnabledException(KNodeModuleId.HTTP)
        }
        return loaded as KNodeHttpModule
    }

    override val methods: List<String> get() = target().methods
    override val statusCodes: Map<Int, String> get() = target().statusCodes

    override fun createServer(
        options: KNodeHttpServerOptions,
        requestListener: ((KNodeHttpIncomingMessage, KNodeHttpServerResponse) -> Unit)?
    ): KNodeHttpServer = target().createServer(options, requestListener)

    override fun request(
        url: String,
        options: KNodeHttpRequestOptions,
        callback: ((KNodeHttpIncomingMessage) -> Unit)?
    ): KNodeHttpClientRequest = target().request(url, options, callback)

    override fun get(
        url: String,
        options: KNodeHttpRequestOptions,
        callback: ((KNodeHttpIncomingMessage) -> Unit)?
    ): KNodeHttpClientRequest = target().get(url, options, callback)
}
