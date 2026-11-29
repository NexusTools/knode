package com.nexustools.knode.model

/**
 * Server creation options for `http2.createServer` and `http2.createSecureServer`.
 */
data class KNodeHttp2ServerOptions(
    val settings: KNodeHttp2Settings = KNodeHttp2Settings(),
    val allowHTTP1: Boolean = false,
    val tls: KNodeTlsOptions? = null
)
