package com.nexustools.knode.system.dns

/**
 * RFC 3403 `NAPTR` Naming Authority Pointer record payload.
 */
data class KNodeDnsNaptrRecordData(
    val order: Int,
    val preference: Int,
    val flags: String,
    val services: String,
    val regexp: String,
    val replacement: String
) : KNodeDnsRecordData
