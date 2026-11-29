package com.nexustools.knode.ftp.common

/**
 * FTP data representation type (`TYPE A`, `TYPE I`, `TYPE E`).
 */
enum class FtpTransferMode(val typeCode: String) {
    ASCII("A"),
    BINARY("I"),
    EBCDIC("E");

    companion object {
        fun fromTypeCode(code: String): FtpTransferMode? =
            entries.firstOrNull { it.typeCode.equals(code.trim(), ignoreCase = true) }
    }
}
