package com.nexustools.knode.mail.imap

import com.nexustools.knode.io.KNodeDisposable

/**
 * Async mailbox storage SPI backing [ImapServer] (`INBOX`/folders, UIDPLUS, flags, search, and IDLE events).
 */
interface ImapMailboxStore {
    data class StoredMessage(
        val uid: Long,
        val rawBytes: ByteArray,
        val flags: Set<String> = emptySet(),
        val internalDate: String = "01-Jan-2026 00:00:00 +0000"
    )

    data class MailboxEvent(
        val username: String,
        val mailbox: String,
        val exists: Int,
        val expungedSequence: Int? = null
    )

    suspend fun listMailboxes(username: String, reference: String, pattern: String): List<ImapMailboxInfo>
    suspend fun listSubscribed(username: String, reference: String, pattern: String): List<ImapMailboxInfo>
    suspend fun subscribe(username: String, mailbox: String)
    suspend fun unsubscribe(username: String, mailbox: String)
    suspend fun createMailbox(username: String, mailbox: String)
    suspend fun deleteMailbox(username: String, mailbox: String)
    suspend fun renameMailbox(username: String, oldName: String, newName: String)
    suspend fun status(username: String, mailbox: String): ImapMailboxInfo
    suspend fun selectMailbox(username: String, mailbox: String, readOnly: Boolean): ImapMailboxInfo
    suspend fun appendMessage(
        username: String,
        mailbox: String,
        rawBytes: ByteArray,
        flags: Set<String> = emptySet(),
        internalDate: String? = null
    ): Long
    suspend fun getMessages(username: String, mailbox: String): List<StoredMessage>
    suspend fun storeFlags(
        username: String,
        mailbox: String,
        uids: List<Long>,
        mode: String,
        flags: Set<String>
    ): List<StoredMessage>
    suspend fun copyMessages(username: String, sourceMailbox: String, destMailbox: String, uids: List<Long>): List<Pair<Long, Long>>
    suspend fun moveMessages(username: String, sourceMailbox: String, destMailbox: String, uids: List<Long>): List<Pair<Long, Long>>
    suspend fun expunge(username: String, mailbox: String): List<Int>
    fun subscribeNotifications(username: String, mailbox: String, listener: (MailboxEvent) -> Unit): KNodeDisposable
}
