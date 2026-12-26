package com.nexustools.knode.mail.smtp

/**
 * Optional validator invoked during SMTP `RCPT TO` handling.
 * Return `null` to accept the recipient, or an [SmtpResponse] to reject it immediately.
 */
fun interface SmtpRecipientValidator {
    suspend fun validate(mailFrom: String, rcptTo: String, session: SmtpServerSession): SmtpResponse?
}
