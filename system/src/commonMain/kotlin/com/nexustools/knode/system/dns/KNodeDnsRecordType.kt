package com.nexustools.knode.system.dns

/**
 * Standard DNS Resource Record (RR) type codes supported by [KNodeDnsWireCodec].
 */
enum class KNodeDnsRecordType(val code: Int) {
    A(1),
    NS(2),
    CNAME(5),
    SOA(6),
    PTR(12),
    MX(15),
    TXT(16),
    AAAA(28),
    SRV(33),
    NAPTR(35),
    OPT(41),
    ANY(255),
    CAA(257),
    UNKNOWN(0);

    companion object {
        fun fromCode(code: Int): KNodeDnsRecordType =
            entries.firstOrNull { it.code == code && it != UNKNOWN } ?: UNKNOWN
    }
}
