package com.nexustools.knode.api

import com.nexustools.knode.model.KNodeHttpRequestOptions
import com.nexustools.knode.model.KNodeHttpServerOptions
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:http` module contract for HTTP servers and client requests.
 */
interface KNodeHttpModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.HTTP

    val methods: List<String>
    val statusCodes: Map<Int, String>

    fun createServer(
        options: KNodeHttpServerOptions = KNodeHttpServerOptions(),
        requestListener: ((KNodeHttpIncomingMessage, KNodeHttpServerResponse) -> Unit)? = null
    ): KNodeHttpServer

    fun request(
        url: String,
        options: KNodeHttpRequestOptions = KNodeHttpRequestOptions(),
        callback: ((KNodeHttpIncomingMessage) -> Unit)? = null
    ): KNodeHttpClientRequest

    fun get(
        url: String,
        options: KNodeHttpRequestOptions = KNodeHttpRequestOptions(),
        callback: ((KNodeHttpIncomingMessage) -> Unit)? = null
    ): KNodeHttpClientRequest
}
