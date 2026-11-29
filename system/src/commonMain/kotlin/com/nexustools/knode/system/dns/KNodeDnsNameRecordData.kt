package com.nexustools.knode.system.dns

/**
 * Domain-name target payload for `NS`, `CNAME`, and `PTR` records.
 */
data class KNodeDnsNameRecordData(
    val domainName: String
) : KNodeDnsRecordData
