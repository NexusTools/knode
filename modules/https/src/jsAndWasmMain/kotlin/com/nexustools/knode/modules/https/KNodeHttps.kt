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

/**
 * JS/Wasm `node:https` entry point delegating to the registered Node.js or Web implementation.
 */
actual object KNodeHttps : KNodeHttpsModule {
    internal actual fun isNativeBackend(): Boolean = false

    private fun target(): KNodeHttpsModule {
        val resolved = KNodeModuleRegistry.getFastOrLoad(KNodeModuleId.HTTPS)
        if (resolved === this) {
            throw KNodeModuleNotEnabledException(KNodeModuleId.HTTPS)
        }
        return resolved as KNodeHttpsModule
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
