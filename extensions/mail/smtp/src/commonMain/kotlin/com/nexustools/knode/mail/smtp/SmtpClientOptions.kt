package com.nexustools.knode.mail.smtp

import com.nexustools.knode.mail.common.MailAuthMechanism
import com.nexustools.knode.mail.common.MailSecurityMode
import com.nexustools.knode.model.KNodeTlsConnectOptions

/**
 * Configuration options for [SmtpClient].
 */
data class SmtpClientOptions(
    val host: String = "127.0.0.1",
    val port: Int = 25,
    val security: MailSecurityMode = MailSecurityMode.STARTTLS_OPTIONAL,
    val tlsOptions: KNodeTlsConnectOptions = KNodeTlsConnectOptions(),
    val ehloDomain: String = "localhost",
    val username: String? = null,
    val password: String? = null,
    val accessToken: String? = null,
    val authMechanisms: List<MailAuthMechanism> = listOf(
        MailAuthMechanism.PLAIN,
        MailAuthMechanism.LOGIN,
        MailAuthMechanism.CRAM_MD5,
        MailAuthMechanism.XOAUTH2
    ),
    val connectTimeoutMs: Long = 30_000L,
    val commandTimeoutMs: Long = 30_000L
)
