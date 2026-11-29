package com.nexustools.knode.mail.pop3

/**
 * Storage abstraction backing [Pop3Server] maildrops.
 */
interface Pop3MailboxStore {
    /** Immutable snapshot of a stored message in a POP3 maildrop. */
    data class StoredMessage(
        val uid: String,
        val rawBytes: ByteArray,
        val sizeOctets: Int = rawBytes.size
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is StoredMessage) return false
            return uid == other.uid &&
                sizeOctets == other.sizeOctets &&
                rawBytes.contentEquals(other.rawBytes)
        }

        override fun hashCode(): Int {
            var result = uid.hashCode()
            result = 31 * result + rawBytes.contentHashCode()
            result = 31 * result + sizeOctets
            return result
        }
    }

    /** Returns the ordered snapshot of messages in [username]'s maildrop upon entering TRANSACTION state. */
    suspend fun listMessages(username: String): List<StoredMessage>

    /** Permanently deletes the specified [deletedUids] upon clean POP3 `QUIT` (UPDATE state). */
    suspend fun commitDeletions(username: String, deletedUids: Set<String>)
}
