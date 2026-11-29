package com.nexustools.knode.model

import com.nexustools.knode.buffer.KNodeBuffer

/**
 * Peer X.509 certificate metadata returned by `tls.TLSSocket.getPeerCertificate`.
 */
data class KNodeTlsPeerCertificate(
    val subject: Map<String, String> = emptyMap(),
    val issuer: Map<String, String> = emptyMap(),
    val validFrom: String = "",
    val validTo: String = "",
    val fingerprint256: String = "",
    val serialNumber: String = "",
    val subjectAltName: String? = null,
    val raw: KNodeBuffer? = null
)
