package com.nexustools.knode.mail.smtp

/**
 * Delivery outcome returned by [SmtpClient.sendMail] and [SmtpClient.sendStream].
 */
data class SmtpSendResult(
    val messageId: String?,
    val acceptedRecipients: List<String>,
    val rejectedRecipients: Map<String, SmtpResponse> = emptyMap(),
    val finalResponse: SmtpResponse
)
