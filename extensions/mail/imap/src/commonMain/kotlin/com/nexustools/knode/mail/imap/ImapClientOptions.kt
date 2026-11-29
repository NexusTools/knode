package com.nexustools.knode.mail.imap

import com.nexustools.knode.mail.common.MailSecurityMode
import com.nexustools.knode.model.KNodeTlsConnectOptions

/**
 * Configuration options for [ImapClient].
 */
data class ImapClientOptions(
    val host: String = "127.0.0.1",
    val port: Int = 143,
    val security: MailSecurityMode = MailSecurityMode.STARTTLS_OPTIONAL,
    val tlsOptions: KNodeTlsConnectOptions = KNodeTlsConnectOptions(),
    val username: String? = null,
    val password: String? = null,
    val accessToken: String? = null,
    val connectTimeoutMs: Long = 30_000L,
    val commandTimeoutMs: Long = 30_000L
)
