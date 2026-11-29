package com.nexustools.knode.system.dns

/**
 * RFC 1035 `SOA` Start of Authority record payload.
 */
data class KNodeDnsSoaRecordData(
    val mname: String,
    val rname: String,
    val serial: Long,
    val refresh: Int,
    val retry: Int,
    val expire: Int,
    val minimum: Long
) : KNodeDnsRecordData
