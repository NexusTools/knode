package com.nexustools.knode.model

/**
 * Configuration options for `https.createServer`.
 */
data class KNodeHttpsServerOptions(
    val tls: KNodeTlsOptions = KNodeTlsOptions(),
    val http: KNodeHttpServerOptions = KNodeHttpServerOptions()
)
