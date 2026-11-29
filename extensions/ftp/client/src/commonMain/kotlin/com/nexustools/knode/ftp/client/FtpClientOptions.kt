package com.nexustools.knode.ftp.client

import com.nexustools.knode.ftp.common.FtpDataChannelMode
import com.nexustools.knode.ftp.common.FtpSecurityMode
import com.nexustools.knode.ftp.common.FtpTransferMode
import com.nexustools.knode.model.KNodeTlsConnectOptions

/**
 * Configuration options for [FtpClient].
 */
data class FtpClientOptions(
    val host: String = "127.0.0.1",
    val port: Int = 21,
    val username: String = "anonymous",
    val password: String = "anonymous@",
    val security: FtpSecurityMode = FtpSecurityMode.PLAIN,
    val tlsOptions: KNodeTlsConnectOptions = KNodeTlsConnectOptions(),
    val dataChannelMode: FtpDataChannelMode = FtpDataChannelMode.EXTENDED_PASSIVE,
    val transferMode: FtpTransferMode = FtpTransferMode.BINARY,
    val connectTimeoutMs: Long = 30_000L,
    val commandTimeoutMs: Long = 30_000L,
    val utf8: Boolean = true,
    val strictPassiveHost: Boolean = true
)
