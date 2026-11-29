package com.nexustools.knode.model

/**
 * Mail exchange DNS record returned by `dns.resolveMx`.
 */
data class KNodeDnsMxRecord(
    val exchange: String,
    val priority: Int
)
