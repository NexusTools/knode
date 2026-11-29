package com.nexustools.knode.ftp.common

/**
 * RFC 2228 / 4217 data channel protection level (`PROT`).
 */
enum class FtpProtectionLevel(val protCode: String) {
    CLEAR("C"),
    SAFE("S"),
    CONFIDENTIAL("E"),
    PRIVATE("P");

    companion object {
        fun fromProtCode(code: String): FtpProtectionLevel? =
            entries.firstOrNull { it.protCode.equals(code.trim(), ignoreCase = true) }
    }
}
