package com.nexustools.knode.system.dns

/**
 * Complete RFC 1035 DNS message header and resource-record sections.
 */
data class KNodeDnsPacket(
    val id: Int,
    val isResponse: Boolean = false,
    val opcode: Int = 0,
    val authoritativeAnswer: Boolean = false,
    val truncated: Boolean = false,
    val recursionDesired: Boolean = true,
    val recursionAvailable: Boolean = false,
    val responseCode: Int = 0,
    val questions: List<KNodeDnsQuestion> = emptyList(),
    val answers: List<KNodeDnsRecord> = emptyList(),
    val authorities: List<KNodeDnsRecord> = emptyList(),
    val additionals: List<KNodeDnsRecord> = emptyList()
)
