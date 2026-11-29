package com.nexustools.knode.mail.imap

/**
 * Structured result item returned by IMAP `FETCH` / `UID FETCH`.
 */
data class ImapFetchItem(
    val sequenceNumber: Int,
    val uid: Long? = null,
    val flags: Set<String> = emptySet(),
    val internalDate: String? = null,
    val rfc822Size: Long? = null,
    val rawBody: ByteArray? = null,
    val headerBytes: ByteArray? = null,
    val textBytes: ByteArray? = null,
    val envelopeSummary: String? = null,
    val bodyStructure: String? = null,
    val attributes: Map<String, Any?> = emptyMap()
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ImapFetchItem) return false
        return sequenceNumber == other.sequenceNumber &&
            uid == other.uid &&
            flags == other.flags &&
            internalDate == other.internalDate &&
            rfc822Size == other.rfc822Size &&
            (if (rawBody == null) other.rawBody == null else other.rawBody != null && rawBody.contentEquals(other.rawBody)) &&
            (if (headerBytes == null) other.headerBytes == null else other.headerBytes != null && headerBytes.contentEquals(other.headerBytes)) &&
            (if (textBytes == null) other.textBytes == null else other.textBytes != null && textBytes.contentEquals(other.textBytes)) &&
            envelopeSummary == other.envelopeSummary &&
            bodyStructure == other.bodyStructure &&
            attributes == other.attributes
    }

    override fun hashCode(): Int {
        var result = sequenceNumber
        result = 31 * result + (uid?.hashCode() ?: 0)
        result = 31 * result + flags.hashCode()
        result = 31 * result + (internalDate?.hashCode() ?: 0)
        result = 31 * result + (rfc822Size?.hashCode() ?: 0)
        result = 31 * result + (rawBody?.contentHashCode() ?: 0)
        result = 31 * result + (headerBytes?.contentHashCode() ?: 0)
        result = 31 * result + (textBytes?.contentHashCode() ?: 0)
        result = 31 * result + (envelopeSummary?.hashCode() ?: 0)
        result = 31 * result + (bodyStructure?.hashCode() ?: 0)
        result = 31 * result + attributes.hashCode()
        return result
    }
}
