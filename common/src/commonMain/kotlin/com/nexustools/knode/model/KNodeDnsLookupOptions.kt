package com.nexustools.knode.model

/**
 * Options for `dns.lookup`.
 */
data class KNodeDnsLookupOptions(
    val family: Int = 0,
    val hints: Int = 0,
    val all: Boolean = false,
    val verbatim: Boolean = false
)
