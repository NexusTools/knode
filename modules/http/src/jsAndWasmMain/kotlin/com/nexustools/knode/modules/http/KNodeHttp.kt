package com.nexustools.knode.modules.http

import com.nexustools.knode.api.KNodeHttpClientRequest
import com.nexustools.knode.api.KNodeHttpIncomingMessage
import com.nexustools.knode.api.KNodeHttpModule
import com.nexustools.knode.api.KNodeHttpServer
import com.nexustools.knode.api.KNodeHttpServerResponse
import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.model.KNodeHttpRequestOptions
import com.nexustools.knode.model.KNodeHttpServerOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * JS/Wasm `node:http` entry point delegating to the registered Node.js or Web implementation.
 */
actual object KNodeHttp : KNodeHttpModule {
    internal actual fun isNativeBackend(): Boolean = false

    private fun target(): KNodeHttpModule {
        val resolved = KNodeModuleRegistry.getFastOrLoad(KNodeModuleId.HTTP)
        if (resolved === this) {
            throw KNodeModuleNotEnabledException(KNodeModuleId.HTTP)
        }
        return resolved as KNodeHttpModule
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

    actual fun createTransportServer(
        transportServer: KNodeNetServer,
        options: KNodeHttpServerOptions,
        requestListener: ((KNodeHttpIncomingMessage, KNodeHttpServerResponse) -> Unit)?
    ): KNodeHttpServer = target().createServer(options, requestListener)

    actual fun sendTransportRequest(
        url: String,
        options: KNodeHttpRequestOptions,
        defaultPort: Int,
        socketOpener: (host: String, port: Int) -> KNodeNetSocket,
        callback: ((KNodeHttpIncomingMessage) -> Unit)?
    ): KNodeHttpClientRequest = target().request(url, options, callback)
}
