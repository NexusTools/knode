package com.nexustools.knode.system.dns

/**
 * Decoded or outbound DNS Resource Record (RR).
 */
data class KNodeDnsRecord(
    val name: String,
    val typeCode: Int,
    val rclass: Int = 1,
    val ttl: Long = 0L,
    val data: KNodeDnsRecordData
) {
    val type: KNodeDnsRecordType
        get() = KNodeDnsRecordType.fromCode(typeCode)
}
