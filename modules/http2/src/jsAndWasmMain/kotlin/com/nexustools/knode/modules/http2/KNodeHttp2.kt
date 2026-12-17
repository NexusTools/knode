package com.nexustools.knode.modules.http2

import com.nexustools.knode.api.KNodeHttp2ClientSession
import com.nexustools.knode.api.KNodeHttp2Module
import com.nexustools.knode.api.KNodeHttp2Server
import com.nexustools.knode.api.KNodeHttp2ServerStream
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.model.KNodeHttp2Constants
import com.nexustools.knode.model.KNodeHttp2ServerOptions
import com.nexustools.knode.model.KNodeHttp2SessionOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * JS/Wasm `node:http2` entry point delegating to the registered Node.js or Web implementation.
 */
actual object KNodeHttp2 : KNodeHttp2Module {
    internal actual fun isNativeBackend(): Boolean = false

    private fun target(): KNodeHttp2Module {
        val resolved = KNodeModuleRegistry.getFastOrLoad(KNodeModuleId.HTTP2)
        if (resolved === this) {
            throw KNodeModuleNotEnabledException(KNodeModuleId.HTTP2)
        }
        return resolved as KNodeHttp2Module
    }

    override val constants: KNodeHttp2Constants
        get() = KNodeHttp2Constants

    override fun connect(
        authority: String,
        options: KNodeHttp2SessionOptions,
        listener: ((KNodeHttp2ClientSession) -> Unit)?
    ): KNodeHttp2ClientSession = target().connect(authority, options, listener)

    override fun createServer(
        options: KNodeHttp2ServerOptions,
        onRequestHandler: ((KNodeHttp2ServerStream, Map<String, String>) -> Unit)?
    ): KNodeHttp2Server = target().createServer(options, onRequestHandler)

    override fun createSecureServer(
        options: KNodeHttp2ServerOptions,
        onRequestHandler: ((KNodeHttp2ServerStream, Map<String, String>) -> Unit)?
    ): KNodeHttp2Server = target().createSecureServer(options, onRequestHandler)
}
