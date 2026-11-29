package com.nexustools.knode.mail.smtp

import com.nexustools.knode.mail.common.MailMessage

/**
 * SMTP envelope (`MAIL FROM` / `RCPT TO`) independent of message headers.
 */
data class SmtpEnvelope(
    val mailFrom: String,
    val rcptTo: List<String>,
    val use8BitMime: Boolean = true,
    val useSmtpUtf8: Boolean = false
) {
    companion object {
        fun fromMessage(message: MailMessage): SmtpEnvelope {
            val fromAddr = message.from?.address.orEmpty()
            val recipients = message.allRecipients().map { it.address }.distinct()
            val needsUtf8 = fromAddr.any { it.code > 127 } || recipients.any { r -> r.any { it.code > 127 } }
            return SmtpEnvelope(
                mailFrom = fromAddr,
                rcptTo = recipients,
                use8BitMime = true,
                useSmtpUtf8 = needsUtf8
            )
        }
    }
}
