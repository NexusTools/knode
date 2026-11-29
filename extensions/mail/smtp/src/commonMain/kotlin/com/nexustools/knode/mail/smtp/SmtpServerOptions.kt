package com.nexustools.knode.mail.smtp

import com.nexustools.knode.mail.common.MailAuthMechanism
import com.nexustools.knode.mail.common.MailSecurityMode
import com.nexustools.knode.model.KNodeTlsOptions

/**
 * Configuration options for [SmtpServer].
 */
data class SmtpServerOptions(
    val host: String = "127.0.0.1",
    val port: Int = 0,
    val domain: String = "localhost",
    val banner: String = "knode ESMTP service ready",
    val security: MailSecurityMode = MailSecurityMode.STARTTLS_OPTIONAL,
    val tlsOptions: KNodeTlsOptions = KNodeTlsOptions(),
    val maxMessageSize: Long = 26_214_400L,
    val requireAuth: Boolean = false,
    val allowedAuthMechanisms: Set<MailAuthMechanism> = setOf(
        MailAuthMechanism.PLAIN,
        MailAuthMechanism.LOGIN,
        MailAuthMechanism.CRAM_MD5,
        MailAuthMechanism.XOAUTH2
    ),
    val maxConnections: Int = 128
)
