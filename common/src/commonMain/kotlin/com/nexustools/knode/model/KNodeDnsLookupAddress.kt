package com.nexustools.knode.model

/**
 * Resolved IP address record returned by `dns.lookup`.
 */
data class KNodeDnsLookupAddress(
    val address: String,
    val family: Int
)
