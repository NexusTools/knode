package com.nexustools.knode.model

/**
 * Client session options for `http2.connect`.
 */
data class KNodeHttp2SessionOptions(
    val settings: KNodeHttp2Settings = KNodeHttp2Settings(),
    val maxDeflateDynamicTableSize: Int = 4096,
    val maxSessionMemory: Int = 10,
    val tls: KNodeTlsConnectOptions? = null
)
