package com.nexustools.knode.system.dns

/**
 * RFC 6844 `CAA` Certification Authority Authorization record payload.
 */
data class KNodeDnsCaaRecordData(
    val flags: Int,
    val tag: String,
    val value: String
) : KNodeDnsRecordData
