package com.nexustools.knode.model

/**
 * Start-of-Authority DNS record returned by `dns.resolveSoa`.
 */
data class KNodeDnsSoaRecord(
    val nsname: String,
    val hostmaster: String,
    val serial: Long,
    val refresh: Int,
    val retry: Int,
    val expire: Int,
    val minttl: Int
)
