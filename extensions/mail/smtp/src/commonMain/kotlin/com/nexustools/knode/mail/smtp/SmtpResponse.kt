package com.nexustools.knode.mail.smtp

/**
 * Immutable RFC 5321 / RFC 2034 SMTP reply with 3-digit code, optional enhanced status code,
 * and multi-line text payload.
 */
data class SmtpResponse(
    val code: Int,
    val lines: List<String>,
    val enhancedCode: String? = extractEnhancedCode(lines),
    val message: String = lines.joinToString("\n")
) {
    val isPositive: Boolean get() = code in 200..299
    val isPositiveIntermediate: Boolean get() = code in 300..399
    val isTransientNegative: Boolean get() = code in 400..499
    val isPermanentNegative: Boolean get() = code in 500..599
    val isError: Boolean get() = code >= 400

    fun format(): String {
        val codeStr = code.toString().padStart(3, '0')
        if (lines.isEmpty()) return "$codeStr \r\n"
        if (lines.size == 1) return "$codeStr ${lines[0]}\r\n"
        return buildString {
            for (i in 0 until lines.size - 1) {
                append(codeStr).append('-').append(lines[i]).append("\r\n")
            }
            append(codeStr).append(' ').append(lines.last()).append("\r\n")
        }
    }

    companion object {
        private val ENHANCED_REGEX = Regex("""^([245]\.\d{1,3}\.\d{1,3})\b""")

        fun single(code: Int, message: String): SmtpResponse =
            SmtpResponse(code = code, lines = listOf(message))

        private fun extractEnhancedCode(lines: List<String>): String? {
            val first = lines.firstOrNull()?.trimStart() ?: return null
            return ENHANCED_REGEX.find(first)?.groupValues?.get(1)
        }
    }
}
