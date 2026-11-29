package com.nexustools.knode.system.dns

/**
 * RFC 2782 `SRV` service-locator record payload.
 */
data class KNodeDnsSrvRecordData(
    val priority: Int,
    val weight: Int,
    val port: Int,
    val target: String
) : KNodeDnsRecordData
