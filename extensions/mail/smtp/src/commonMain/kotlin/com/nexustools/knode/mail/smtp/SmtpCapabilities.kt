package com.nexustools.knode.mail.smtp

import com.nexustools.knode.mail.common.MailAuthMechanism

/**
 * ESMTP server capabilities advertised in response to `EHLO`.
 */
data class SmtpCapabilities(
    val serverBanner: String = "",
    val extensions: Set<String> = emptySet(),
    val authMechanisms: Set<MailAuthMechanism> = emptySet(),
    val maxSize: Long? = null,
    val supportsStartTls: Boolean = false,
    val supports8BitMime: Boolean = false,
    val supportsSmtpUtf8: Boolean = false,
    val supportsPipelining: Boolean = false,
    val supportsChunking: Boolean = false
)
