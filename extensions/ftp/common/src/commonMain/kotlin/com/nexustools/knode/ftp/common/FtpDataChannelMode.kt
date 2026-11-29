package com.nexustools.knode.ftp.common

/**
 * FTP data connection establishment strategy.
 */
enum class FtpDataChannelMode {
    PASSIVE,
    EXTENDED_PASSIVE,
    ACTIVE,
    EXTENDED_ACTIVE
}
