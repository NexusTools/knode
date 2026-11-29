package com.nexustools.knode.system.dns

/**
 * RFC 1035 / RFC 2136 DNS header response codes (RCODE).
 */
enum class KNodeDnsResponseCode(val code: Int) {
    NOERROR(0),
    FORMERR(1),
    SERVFAIL(2),
    NXDOMAIN(3),
    NOTIMP(4),
    REFUSED(5);

    companion object {
        fun fromCode(code: Int): KNodeDnsResponseCode =
            entries.firstOrNull { it.code == code } ?: SERVFAIL
    }
}
