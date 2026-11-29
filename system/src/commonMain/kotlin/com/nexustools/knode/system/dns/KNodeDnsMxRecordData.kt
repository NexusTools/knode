package com.nexustools.knode.system.dns

/**
 * `MX` mail-exchanger record payload.
 */
data class KNodeDnsMxRecordData(
    val preference: Int,
    val exchange: String
) : KNodeDnsRecordData
