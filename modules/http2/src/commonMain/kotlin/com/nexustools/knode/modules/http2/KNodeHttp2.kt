package com.nexustools.knode.modules.http2

import com.nexustools.knode.api.KNodeHttp2ClientSession
import com.nexustools.knode.api.KNodeHttp2Module
import com.nexustools.knode.api.KNodeHttp2Server
import com.nexustools.knode.api.KNodeHttp2ServerStream
import com.nexustools.knode.model.KNodeHttp2Constants
import com.nexustools.knode.model.KNodeHttp2ServerOptions
import com.nexustools.knode.model.KNodeHttp2SessionOptions

/**
 * Built-in `node:http2` module providing RFC 9113 client sessions, cleartext (`h2c`) and
 * ALPN-secured TLS servers, multiplexed streams, HPACK headers, flow control, and push promises.
 */
object KNodeHttp2 : KNodeHttp2Module {
    private val delegate: KNodeHttp2Module by lazy { createPlatformHttp2Module() }

    internal fun isNativeBackend(): Boolean = delegate is BasePlatformHttp2Module

    override val constants: KNodeHttp2Constants
        get() = KNodeHttp2Constants

    override fun connect(
        authority: String,
        options: KNodeHttp2SessionOptions,
        listener: ((KNodeHttp2ClientSession) -> Unit)?
    ): KNodeHttp2ClientSession = delegate.connect(authority, options, listener)

    override fun createServer(
        options: KNodeHttp2ServerOptions,
        onRequestHandler: ((KNodeHttp2ServerStream, Map<String, String>) -> Unit)?
    ): KNodeHttp2Server = delegate.createServer(options, onRequestHandler)

    override fun createSecureServer(
        options: KNodeHttp2ServerOptions,
        onRequestHandler: ((KNodeHttp2ServerStream, Map<String, String>) -> Unit)?
    ): KNodeHttp2Server = delegate.createSecureServer(options, onRequestHandler)
}
