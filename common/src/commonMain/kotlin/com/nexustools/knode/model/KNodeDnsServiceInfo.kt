package com.nexustools.knode.model

/**
 * Resolved hostname and service name returned by `dns.lookupService`.
 */
data class KNodeDnsServiceInfo(
    val hostname: String,
    val service: String
)
