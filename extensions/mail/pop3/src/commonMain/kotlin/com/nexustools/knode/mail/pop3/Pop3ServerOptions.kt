package com.nexustools.knode.mail.pop3

import com.nexustools.knode.mail.common.MailAuthMechanism
import com.nexustools.knode.mail.common.MailSecurityMode
import com.nexustools.knode.model.KNodeTlsOptions

/**
 * Configuration options for [Pop3Server].
 */
data class Pop3ServerOptions(
    val host: String = "127.0.0.1",
    val port: Int = 0,
    val bannerHost: String = "localhost",
    val greeting: String = "knode POP3 server ready",
    val security: MailSecurityMode = MailSecurityMode.STARTTLS_OPTIONAL,
    val tlsOptions: KNodeTlsOptions = KNodeTlsOptions(),
    val enableApop: Boolean = true,
    val allowedAuthMechanisms: Set<MailAuthMechanism> = setOf(
        MailAuthMechanism.PLAIN,
        MailAuthMechanism.LOGIN,
        MailAuthMechanism.CRAM_MD5,
        MailAuthMechanism.XOAUTH2
    ),
    val maxConnections: Int = 128
)
