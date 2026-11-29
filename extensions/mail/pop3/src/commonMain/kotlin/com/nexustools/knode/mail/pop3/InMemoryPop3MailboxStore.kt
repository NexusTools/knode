package com.nexustools.knode.mail.pop3

import com.nexustools.knode.mail.common.MailMessage
import com.nexustools.knode.mail.common.MimeEncoder
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Thread-safe in-memory [Pop3MailboxStore] implementation suitable for embedded maildrop
 * hosting and loopback testing.
 */
open class InMemoryPop3MailboxStore : Pop3MailboxStore {
    private val lock = KNodePlatformLock()
    private val maildrops = linkedMapOf<String, MutableList<Pop3MailboxStore.StoredMessage>>()
    private var nextUidSeq: Long = 1L

    fun addMessage(username: String, rawBytes: ByteArray, uid: String? = null): String {
        val key = username.lowercase()
        val copy = rawBytes.copyOf()
        return lock.withLock {
            val assignedUid = uid ?: "uid-${nextUidSeq++}"
            val list = maildrops.getOrPut(key) { mutableListOf() }
            list.add(Pop3MailboxStore.StoredMessage(assignedUid, copy, copy.size))
            assignedUid
        }
    }

    fun addMessage(username: String, message: MailMessage, uid: String? = null): String =
        addMessage(username, MimeEncoder.encode(message), uid)

    fun getMessages(username: String): List<Pop3MailboxStore.StoredMessage> {
        val key = username.lowercase()
        return lock.withLock {
            maildrops[key]?.toList() ?: emptyList()
        }
    }

    fun clear(username: String? = null) {
        lock.withLock {
            if (username == null) {
                maildrops.clear()
            } else {
                maildrops.remove(username.lowercase())
            }
        }
    }

    override suspend fun listMessages(username: String): List<Pop3MailboxStore.StoredMessage> =
        getMessages(username)

    override suspend fun commitDeletions(username: String, deletedUids: Set<String>) {
        if (deletedUids.isEmpty()) return
        val key = username.lowercase()
        lock.withLock {
            maildrops[key]?.removeAll { it.uid in deletedUids }
        }
    }
}
