package com.nexustools.knode.modules.https

import com.nexustools.knode.api.KNodeHttpClientRequest
import com.nexustools.knode.api.KNodeHttpIncomingMessage
import com.nexustools.knode.api.KNodeHttpServer
import com.nexustools.knode.api.KNodeHttpServerResponse
import com.nexustools.knode.api.KNodeHttpsModule
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.model.KNodeHttpsRequestOptions
import com.nexustools.knode.model.KNodeHttpsServerOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

internal class JsDelegatingHttpsModule : KNodeHttpsModule {
    private fun target(): KNodeHttpsModule {
        val loaded = KNodeModuleRegistry.getOrLoad(KNodeModuleId.HTTPS)
        if (loaded === KNodeHttps || loaded === this) {
            throw KNodeModuleNotEnabledException(KNodeModuleId.HTTPS)
        }
        return loaded as KNodeHttpsModule
    }

    override fun createServer(
        options: KNodeHttpsServerOptions,
        requestListener: ((KNodeHttpIncomingMessage, KNodeHttpServerResponse) -> Unit)?
    ): KNodeHttpServer = target().createServer(options, requestListener)

    override fun request(
        url: String,
        options: KNodeHttpsRequestOptions,
        callback: ((KNodeHttpIncomingMessage) -> Unit)?
    ): KNodeHttpClientRequest = target().request(url, options, callback)

    override fun get(
        url: String,
        options: KNodeHttpsRequestOptions,
        callback: ((KNodeHttpIncomingMessage) -> Unit)?
    ): KNodeHttpClientRequest = target().get(url, options, callback)
}
