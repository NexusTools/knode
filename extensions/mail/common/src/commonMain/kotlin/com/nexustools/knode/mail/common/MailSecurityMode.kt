package com.nexustools.knode.mail.common

/**
 * Transport security negotiation mode shared across SMTP, IMAP, and POP3.
 */
enum class MailSecurityMode {
    PLAIN,
    STARTTLS_OPTIONAL,
    STARTTLS_REQUIRED,
    IMPLICIT_TLS
}
