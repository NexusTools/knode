package com.nexustools.knode.ftp.common

/**
 * FTPS transport security negotiation mode.
 */
enum class FtpSecurityMode {
    PLAIN,
    EXPLICIT_TLS,
    IMPLICIT_TLS,
    EXPLICIT_TLS_REQUIRED
}
