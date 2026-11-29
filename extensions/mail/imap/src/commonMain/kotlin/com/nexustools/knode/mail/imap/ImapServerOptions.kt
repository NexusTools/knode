package com.nexustools.knode.mail.imap

import com.nexustools.knode.mail.common.MailAuthMechanism
import com.nexustools.knode.mail.common.MailSecurityMode
import com.nexustools.knode.model.KNodeTlsOptions

/**
 * Configuration options for [ImapServer].
 */
data class ImapServerOptions(
    val host: String = "127.0.0.1",
    val port: Int = 0,
    val greeting: String = "knode IMAP4rev1 service ready",
    val security: MailSecurityMode = MailSecurityMode.STARTTLS_OPTIONAL,
    val tlsOptions: KNodeTlsOptions = KNodeTlsOptions(),
    val allowedAuthMechanisms: Set<MailAuthMechanism> = setOf(
        MailAuthMechanism.PLAIN,
        MailAuthMechanism.XOAUTH2
    ),
    val maxConnections: Int = 128
)
