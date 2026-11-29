package com.nexustools.knode.ftp.server

import com.nexustools.knode.ftp.common.FtpSecurityMode
import com.nexustools.knode.model.KNodeTlsOptions

/**
 * Configuration options for [FtpServer].
 */
data class FtpServerOptions(
    val host: String = "127.0.0.1",
    val port: Int = 0,
    val security: FtpSecurityMode = FtpSecurityMode.PLAIN,
    val tlsOptions: KNodeTlsOptions = KNodeTlsOptions(),
    val passivePortRange: IntRange = 0..0,
    val passivePublicHost: String? = null,
    val greeting: String = "knode FTP server ready",
    val allowAnonymous: Boolean = false,
    val maxConnections: Int = 128,
    val idleTimeoutMs: Long = 300_000L,
    val allowActiveMode: Boolean = true
)
