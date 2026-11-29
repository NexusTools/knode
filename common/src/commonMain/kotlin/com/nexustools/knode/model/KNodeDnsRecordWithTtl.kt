package com.nexustools.knode.model

/**
 * IPv4/IPv6 DNS address record with optional TTL returned by `dns.resolve4` / `dns.resolve6`.
 */
data class KNodeDnsRecordWithTtl(
    val address: String,
    val ttl: Int? = null
)
