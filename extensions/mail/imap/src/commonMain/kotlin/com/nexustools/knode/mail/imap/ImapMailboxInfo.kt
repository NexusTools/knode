package com.nexustools.knode.mail.imap

/**
 * IMAP mailbox descriptor returned by `LIST`, `LSUB`, `STATUS`, `SELECT`, and `EXAMINE`.
 */
data class ImapMailboxInfo(
    val name: String,
    val delimiter: String = "/",
    val attributes: Set<String> = emptySet(),
    val exists: Int = 0,
    val recent: Int = 0,
    val unseen: Int? = null,
    val uidValidity: Long = 1L,
    val uidNext: Long = 1L,
    val flags: List<String> = listOf("\\Answered", "\\Flagged", "\\Deleted", "\\Seen", "\\Draft"),
    val permanentFlags: List<String> = flags,
    val readOnly: Boolean = false
)
