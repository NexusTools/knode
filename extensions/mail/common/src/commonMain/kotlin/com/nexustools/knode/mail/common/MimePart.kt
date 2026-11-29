package com.nexustools.knode.mail.common

/**
 * Recursive MIME entity node representing single-part or multipart bodies.
 */
data class MimePart(
    val headers: MimeHeaders = MimeHeaders(),
    val contentType: MimeContentType = MimeContentType("text", "plain", mapOf("charset" to "utf-8")),
    val bodyBytes: ByteArray = ByteArray(0),
    val bodyText: String? = null,
    val parts: List<MimePart> = emptyList(),
    val filename: String? = null,
    val disposition: String? = null,
    val contentId: String? = null
) {
    val isMultipart: Boolean
        get() = contentType.isMultipart && parts.isNotEmpty()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MimePart) return false
        return headers == other.headers &&
            contentType == other.contentType &&
            bodyBytes.contentEquals(other.bodyBytes) &&
            bodyText == other.bodyText &&
            parts == other.parts &&
            filename == other.filename &&
            disposition == other.disposition &&
            contentId == other.contentId
    }

    override fun hashCode(): Int {
        var result = headers.hashCode()
        result = 31 * result + contentType.hashCode()
        result = 31 * result + bodyBytes.contentHashCode()
        result = 31 * result + (bodyText?.hashCode() ?: 0)
        result = 31 * result + parts.hashCode()
        result = 31 * result + (filename?.hashCode() ?: 0)
        result = 31 * result + (disposition?.hashCode() ?: 0)
        result = 31 * result + (contentId?.hashCode() ?: 0)
        return result
    }
}
