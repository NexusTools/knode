package com.nexustools.knode.mail.smtp

import com.nexustools.knode.mail.common.MailAuthMechanism

/**
 * Async SASL credential verifier for [SmtpServer].
 */
fun interface SmtpAuthenticator {
    suspend fun authenticate(
        mechanism: MailAuthMechanism,
        username: String,
        secret: String
    ): Boolean
}
