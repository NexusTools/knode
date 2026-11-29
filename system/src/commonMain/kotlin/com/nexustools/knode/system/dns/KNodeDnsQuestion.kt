package com.nexustools.knode.system.dns

/**
 * Single DNS question entry (QNAME, QTYPE, QCLASS).
 */
data class KNodeDnsQuestion(
    val name: String,
    val typeCode: Int,
    val qclass: Int = 1
) {
    val type: KNodeDnsRecordType
        get() = KNodeDnsRecordType.fromCode(typeCode)
}
