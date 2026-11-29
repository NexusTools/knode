package com.nexustools.knode.model

/**
 * Service DNS record returned by `dns.resolveSrv`.
 */
data class KNodeDnsSrvRecord(
    val name: String,
    val port: Int,
    val priority: Int,
    val weight: Int
)
