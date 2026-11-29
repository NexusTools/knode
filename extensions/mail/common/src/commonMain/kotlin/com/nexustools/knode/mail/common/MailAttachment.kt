package com.nexustools.knode.mail.common

/**
 * Email attachment or inline MIME resource descriptor.
 */
data class MailAttachment(
    val filename: String,
    val contentType: String = "application/octet-stream",
    val content: ByteArray,
    val contentId: String? = null,
    val disposition: String = if (contentId != null) "inline" else "attachment"
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MailAttachment) return false
        return filename == other.filename &&
            contentType == other.contentType &&
            content.contentEquals(other.content) &&
            contentId == other.contentId &&
            disposition == other.disposition
    }

    override fun hashCode(): Int {
        var result = filename.hashCode()
        result = 31 * result + contentType.hashCode()
        result = 31 * result + content.contentHashCode()
        result = 31 * result + (contentId?.hashCode() ?: 0)
        result = 31 * result + disposition.hashCode()
        return result
    }
}
