package com.nexustools.knode.system.dns

/**
 * IPv4 (`A`) or IPv6 (`AAAA`) address record payload.
 */
data class KNodeDnsAddressRecordData(
    val address: String,
    val isIpv6: Boolean
) : KNodeDnsRecordData
