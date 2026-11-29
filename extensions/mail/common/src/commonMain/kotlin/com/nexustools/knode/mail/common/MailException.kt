package com.nexustools.knode.mail.common

import com.nexustools.knode.exception.KNodeException

/**
 * Structured error for MIME, SMTP, IMAP, and POP3 operations.
 */
class MailException(
    message: String,
    val responseCode: Int? = null,
    val enhancedCode: String? = null,
    val command: String? = null,
    cause: Throwable? = null
) : KNodeException(
    message = message,
    cause = cause,
    code = responseCode?.let { "ERR_MAIL_$it" } ?: "ERR_MAIL"
)
