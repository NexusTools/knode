package com.nexustools.knode.model

import com.nexustools.knode.buffer.KNodeBuffer

/**
 * TLS server and secure-context certificate/key options.
 */
data class KNodeTlsOptions(
    val key: KNodeBuffer? = null,
    val cert: KNodeBuffer? = null,
    val ca: List<KNodeBuffer> = emptyList(),
    val pfx: KNodeBuffer? = null,
    val passphrase: String? = null,
    val ciphers: String? = null,
    val alpnProtocols: List<String> = emptyList(),
    val minVersion: String? = null,
    val maxVersion: String? = null,
    val requestCert: Boolean = false,
    val rejectUnauthorized: Boolean = true,
    val allowHalfOpen: Boolean = false
)
