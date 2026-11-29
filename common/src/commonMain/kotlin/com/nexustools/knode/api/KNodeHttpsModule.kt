package com.nexustools.knode.api

import com.nexustools.knode.model.KNodeHttpsRequestOptions
import com.nexustools.knode.model.KNodeHttpsServerOptions
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:https` module contract for TLS-secured HTTP servers and client requests.
 */
interface KNodeHttpsModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.HTTPS

    fun createServer(
        options: KNodeHttpsServerOptions,
        requestListener: ((KNodeHttpIncomingMessage, KNodeHttpServerResponse) -> Unit)? = null
    ): KNodeHttpServer

    fun request(
        url: String,
        options: KNodeHttpsRequestOptions = KNodeHttpsRequestOptions(),
        callback: ((KNodeHttpIncomingMessage) -> Unit)? = null
    ): KNodeHttpClientRequest

    fun get(
        url: String,
        options: KNodeHttpsRequestOptions = KNodeHttpsRequestOptions(),
        callback: ((KNodeHttpIncomingMessage) -> Unit)? = null
    ): KNodeHttpClientRequest
}
