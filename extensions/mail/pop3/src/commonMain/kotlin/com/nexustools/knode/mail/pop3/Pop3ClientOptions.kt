package com.nexustools.knode.mail.pop3

import com.nexustools.knode.mail.common.MailAuthMechanism
import com.nexustools.knode.mail.common.MailSecurityMode
import com.nexustools.knode.model.KNodeTlsConnectOptions

/**
 * Configuration options for [Pop3Client].
 */
data class Pop3ClientOptions(
    val host: String = "127.0.0.1",
    val port: Int = 110,
    val security: MailSecurityMode = MailSecurityMode.STARTTLS_OPTIONAL,
    val tlsOptions: KNodeTlsConnectOptions = KNodeTlsConnectOptions(),
    val username: String? = null,
    val password: String? = null,
    val accessToken: String? = null,
    val useApopIfAvailable: Boolean = true,
    val authMechanisms: List<MailAuthMechanism> = listOf(
        MailAuthMechanism.PLAIN,
        MailAuthMechanism.CRAM_MD5,
        MailAuthMechanism.XOAUTH2
    ),
    val connectTimeoutMs: Long = 30_000L,
    val commandTimeoutMs: Long = 30_000L
)
