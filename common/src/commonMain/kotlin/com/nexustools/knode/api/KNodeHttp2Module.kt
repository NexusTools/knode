package com.nexustools.knode.api

import com.nexustools.knode.model.KNodeHttp2Constants
import com.nexustools.knode.model.KNodeHttp2ServerOptions
import com.nexustools.knode.model.KNodeHttp2SessionOptions
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:http2` module contract for HTTP/2 client sessions and servers.
 */
interface KNodeHttp2Module : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.HTTP2

    val constants: KNodeHttp2Constants
        get() = KNodeHttp2Constants

    fun connect(
        authority: String,
        options: KNodeHttp2SessionOptions = KNodeHttp2SessionOptions(),
        listener: ((KNodeHttp2ClientSession) -> Unit)? = null
    ): KNodeHttp2ClientSession

    fun createServer(
        options: KNodeHttp2ServerOptions = KNodeHttp2ServerOptions(),
        onRequestHandler: ((KNodeHttp2ServerStream, Map<String, String>) -> Unit)? = null
    ): KNodeHttp2Server

    fun createSecureServer(
        options: KNodeHttp2ServerOptions,
        onRequestHandler: ((KNodeHttp2ServerStream, Map<String, String>) -> Unit)? = null
    ): KNodeHttp2Server
}
