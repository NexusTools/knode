package com.nexustools.knode.model

import com.nexustools.knode.buffer.KNodeBuffer

/**
 * TLS client connection options for `tls.connect`.
 */
data class KNodeTlsConnectOptions(
    val port: Int = 443,
    val host: String = "127.0.0.1",
    val servername: String? = host,
    val key: KNodeBuffer? = null,
    val cert: KNodeBuffer? = null,
    val ca: List<KNodeBuffer> = emptyList(),
    val alpnProtocols: List<String> = emptyList(),
    val rejectUnauthorized: Boolean = true,
    val minVersion: String? = null,
    val maxVersion: String? = null,
    val timeoutMs: Long = 0L
)
