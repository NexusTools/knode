package com.nexustools.knode.ftp.common

/**
 * Immutable FTP server response containing a 3-digit reply code and one or more text lines.
 */
data class FtpReply(
    val code: Int,
    val lines: List<String>,
    val message: String = lines.joinToString("\n")
) {
    val replyCode: FtpReplyCode?
        get() = FtpReplyCode.fromCode(code)

    val replyClass: FtpReplyCode.ReplyClass
        get() = FtpReplyCode.classify(code)

    val isPreliminary: Boolean
        get() = code in 100..199

    val isPositive: Boolean
        get() = code in 200..299

    val isPositiveCompletion: Boolean
        get() = code in 200..299

    val isPositiveIntermediate: Boolean
        get() = code in 300..399

    val isTransientNegative: Boolean
        get() = code in 400..499

    val isPermanentNegative: Boolean
        get() = code in 500..599

    val isError: Boolean
        get() = code >= 400

    fun format(): String {
        val codePrefix = code.toString().padStart(3, '0')
        if (lines.isEmpty()) {
            return "$codePrefix \r\n"
        }
        if (lines.size == 1) {
            return "$codePrefix ${lines[0]}\r\n"
        }
        return buildString {
            for (i in 0 until lines.size - 1) {
                val line = lines[i]
                if (i == 0) {
                    append(codePrefix).append('-').append(line).append("\r\n")
                } else {
                    if (line.length >= 4 && line.startsWith(codePrefix) && line[3] == ' ') {
                        append(' ').append(line).append("\r\n")
                    } else {
                        append(line).append("\r\n")
                    }
                }
            }
            append(codePrefix).append(' ').append(lines.last()).append("\r\n")
        }
    }

    companion object {
        fun single(code: Int, message: String): FtpReply =
            FtpReply(code = code, lines = listOf(message), message = message)

        fun of(replyCode: FtpReplyCode, message: String = replyCode.defaultMessage): FtpReply =
            single(replyCode.code, message)
    }
}
