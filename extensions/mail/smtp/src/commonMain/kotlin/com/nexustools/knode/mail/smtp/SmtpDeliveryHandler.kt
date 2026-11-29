package com.nexustools.knode.mail.smtp

/**
 * Async message delivery hook invoked by [SmtpServer] after `DATA` terminates with `\r\n.\r\n`.
 */
fun interface SmtpDeliveryHandler {
    suspend fun onDeliver(
        mailFrom: String,
        rcptTo: List<String>,
        rawMessage: ByteArray,
        session: SmtpServerSession
    ): SmtpResponse
}
