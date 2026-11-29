package com.nexustools.knode.ftp.common

import com.nexustools.knode.exception.KNodeException

/**
 * Structured FTP error carrying optional server reply code, full reply, and originating command.
 */
class FtpException(
    message: String,
    val replyCode: Int? = null,
    val reply: FtpReply? = null,
    val command: String? = null,
    cause: Throwable? = null
) : KNodeException(
    message = message,
    cause = cause,
    code = replyCode?.let { "ERR_FTP_$it" } ?: "ERR_FTP"
)
