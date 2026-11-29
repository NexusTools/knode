package com.nexustools.knode.mail.imap

import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.mail.common.MailException
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Thread-safe in-memory [ImapMailboxStore] supporting per-user folders, UID assignment,
 * `UIDPLUS` copy/move, `EXPUNGE`, and real-time `IDLE` notifications.
 */
class InMemoryImapMailboxStore : ImapMailboxStore {
    private class FolderState(
        val name: String,
        val uidValidity: Long,
        var uidNext: Long = 1L,
        var subscribed: Boolean = true,
        val messages: MutableList<MutableMessage> = mutableListOf()
    )

    private class MutableMessage(
        val uid: Long,
        val rawBytes: ByteArray,
        val flags: MutableSet<String>,
        val internalDate: String
    ) {
        fun snapshot(): ImapMailboxStore.StoredMessage = ImapMailboxStore.StoredMessage(
            uid = uid,
            rawBytes = rawBytes.copyOf(),
            flags = flags.toSet(),
            internalDate = internalDate
        )
    }

    private class ListenerEntry(
        val username: String,
        val mailbox: String,
        val listener: (ImapMailboxStore.MailboxEvent) -> Unit
    )

    private val lock = KNodePlatformLock()
    private val userFolders = linkedMapOf<String, MutableMap<String, FolderState>>()
    private val listeners = mutableListOf<ListenerEntry>()
    private var nextUidValidity = 100L

    private fun ensureUserLocked(username: String): MutableMap<String, FolderState> {
        val map = userFolders.getOrPut(username) { linkedMapOf() }
        if (!map.containsKey("INBOX")) {
            map["INBOX"] = FolderState("INBOX", ++nextUidValidity)
        }
        return map
    }

    private fun canonicalName(name: String): String =
        if (name.equals("INBOX", ignoreCase = true)) "INBOX" else name

    private fun requireFolderLocked(username: String, mailbox: String): FolderState {
        val map = ensureUserLocked(username)
        val canon = canonicalName(mailbox)
        return map[canon] ?: throw MailException("Mailbox '$mailbox' does not exist", command = "SELECT")
    }

    override suspend fun listMailboxes(username: String, reference: String, pattern: String): List<ImapMailboxInfo> =
        lock.withLock {
            val map = ensureUserLocked(username)
            val fullPattern = (reference + pattern).ifEmpty { "*" }
            map.values
                .filter { matchesImapPattern(it.name, fullPattern) }
                .map { toInfo(it, readOnly = false) }
        }

    override suspend fun listSubscribed(username: String, reference: String, pattern: String): List<ImapMailboxInfo> =
        lock.withLock {
            val map = ensureUserLocked(username)
            val fullPattern = (reference + pattern).ifEmpty { "*" }
            map.values
                .filter { it.subscribed && matchesImapPattern(it.name, fullPattern) }
                .map { toInfo(it, readOnly = false) }
        }

    override suspend fun subscribe(username: String, mailbox: String) {
        lock.withLock {
            requireFolderLocked(username, mailbox).subscribed = true
        }
    }

    override suspend fun unsubscribe(username: String, mailbox: String) {
        lock.withLock {
            requireFolderLocked(username, mailbox).subscribed = false
        }
    }

    override suspend fun createMailbox(username: String, mailbox: String) {
        lock.withLock {
            val map = ensureUserLocked(username)
            val canon = canonicalName(mailbox)
            if (map.containsKey(canon)) throw MailException("Mailbox '$mailbox' already exists")
            map[canon] = FolderState(canon, ++nextUidValidity)
        }
    }

    override suspend fun deleteMailbox(username: String, mailbox: String) {
        lock.withLock {
            val map = ensureUserLocked(username)
            val canon = canonicalName(mailbox)
            if (canon == "INBOX") throw MailException("Cannot delete INBOX")
            if (map.remove(canon) == null) throw MailException("Mailbox '$mailbox' does not exist")
        }
    }

    override suspend fun renameMailbox(username: String, oldName: String, newName: String) {
        lock.withLock {
            val map = ensureUserLocked(username)
            val oldCanon = canonicalName(oldName)
            val newCanon = canonicalName(newName)
            val existing = map.remove(oldCanon) ?: throw MailException("Mailbox '$oldName' does not exist")
            if (map.containsKey(newCanon)) throw MailException("Mailbox '$newName' already exists")
            map[newCanon] = FolderState(
                name = newCanon,
                uidValidity = existing.uidValidity,
                uidNext = existing.uidNext,
                subscribed = existing.subscribed,
                messages = existing.messages
            )
        }
    }

    override suspend fun status(username: String, mailbox: String): ImapMailboxInfo = lock.withLock {
        toInfo(requireFolderLocked(username, mailbox), readOnly = false)
    }

    override suspend fun selectMailbox(username: String, mailbox: String, readOnly: Boolean): ImapMailboxInfo =
        lock.withLock {
            toInfo(requireFolderLocked(username, mailbox), readOnly = readOnly)
        }

    override suspend fun appendMessage(
        username: String,
        mailbox: String,
        rawBytes: ByteArray,
        flags: Set<String>,
        internalDate: String?
    ): Long {
        val (uid, event) = lock.withLock {
            val folder = requireFolderLocked(username, mailbox)
            val assignedUid = folder.uidNext++
            val flagSet = flags.toMutableSet()
            flagSet.add("\\Recent")
            folder.messages.add(
                MutableMessage(
                    uid = assignedUid,
                    rawBytes = rawBytes.copyOf(),
                    flags = flagSet,
                    internalDate = internalDate ?: "01-Jan-2026 00:00:00 +0000"
                )
            )
            assignedUid to ImapMailboxStore.MailboxEvent(username, folder.name, folder.messages.size)
        }
        notifyListeners(event)
        return uid
    }

    override suspend fun getMessages(username: String, mailbox: String): List<ImapMailboxStore.StoredMessage> =
        lock.withLock {
            requireFolderLocked(username, mailbox).messages.map { it.snapshot() }
        }

    override suspend fun storeFlags(
        username: String,
        mailbox: String,
        uids: List<Long>,
        mode: String,
        flags: Set<String>
    ): List<ImapMailboxStore.StoredMessage> = lock.withLock {
        val folder = requireFolderLocked(username, mailbox)
        val uidSet = uids.toSet()
        val normMode = mode.uppercase()
        val updated = mutableListOf<ImapMailboxStore.StoredMessage>()
        for (msg in folder.messages) {
            if (msg.uid in uidSet) {
                when {
                    normMode.startsWith("+") -> msg.flags.addAll(flags)
                    normMode.startsWith("-") -> msg.flags.removeAll(flags)
                    else -> {
                        msg.flags.clear()
                        msg.flags.addAll(flags)
                    }
                }
                updated.add(msg.snapshot())
            }
        }
        updated
    }

    override suspend fun copyMessages(
        username: String,
        sourceMailbox: String,
        destMailbox: String,
        uids: List<Long>
    ): List<Pair<Long, Long>> {
        val (pairs, event) = lock.withLock {
            val src = requireFolderLocked(username, sourceMailbox)
            val dst = requireFolderLocked(username, destMailbox)
            val uidSet = uids.toSet()
            val mapped = mutableListOf<Pair<Long, Long>>()
            for (msg in src.messages) {
                if (msg.uid in uidSet) {
                    val newUid = dst.uidNext++
                    dst.messages.add(
                        MutableMessage(
                            uid = newUid,
                            rawBytes = msg.rawBytes.copyOf(),
                            flags = msg.flags.toMutableSet(),
                            internalDate = msg.internalDate
                        )
                    )
                    mapped.add(msg.uid to newUid)
                }
            }
            mapped to ImapMailboxStore.MailboxEvent(username, dst.name, dst.messages.size)
        }
        if (pairs.isNotEmpty()) notifyListeners(event)
        return pairs
    }

    override suspend fun moveMessages(
        username: String,
        sourceMailbox: String,
        destMailbox: String,
        uids: List<Long>
    ): List<Pair<Long, Long>> {
        val pairs = copyMessages(username, sourceMailbox, destMailbox, uids)
        if (pairs.isNotEmpty()) {
            val uidSet = uids.toSet()
            val expungedEvents = mutableListOf<ImapMailboxStore.MailboxEvent>()
            lock.withLock {
                val src = requireFolderLocked(username, sourceMailbox)
                var idx = 0
                while (idx < src.messages.size) {
                    if (src.messages[idx].uid in uidSet) {
                        src.messages.removeAt(idx)
                        expungedEvents.add(ImapMailboxStore.MailboxEvent(username, src.name, src.messages.size, expungedSequence = idx + 1))
                    } else {
                        idx++
                    }
                }
            }
            expungedEvents.forEach(::notifyListeners)
        }
        return pairs
    }

    override suspend fun expunge(username: String, mailbox: String): List<Int> {
        val (expungedSeqs, events) = lock.withLock {
            val folder = requireFolderLocked(username, mailbox)
            val seqs = mutableListOf<Int>()
            val evs = mutableListOf<ImapMailboxStore.MailboxEvent>()
            var idx = 0
            while (idx < folder.messages.size) {
                if ("\\Deleted" in folder.messages[idx].flags) {
                    folder.messages.removeAt(idx)
                    val seq = idx + 1
                    seqs.add(seq)
                    evs.add(ImapMailboxStore.MailboxEvent(username, folder.name, folder.messages.size, expungedSequence = seq))
                } else {
                    idx++
                }
            }
            seqs to evs
        }
        events.forEach(::notifyListeners)
        return expungedSeqs
    }

    override fun subscribeNotifications(
        username: String,
        mailbox: String,
        listener: (ImapMailboxStore.MailboxEvent) -> Unit
    ): KNodeDisposable {
        val entry = ListenerEntry(username, canonicalName(mailbox), listener)
        lock.withLock { listeners.add(entry) }
        return object : KNodeDisposable {
            private var disposed = false
            override val isDisposed: Boolean get() = disposed
            override fun dispose() {
                if (!disposed) {
                    disposed = true
                    lock.withLock { listeners.remove(entry) }
                }
            }
        }
    }

    private fun notifyListeners(event: ImapMailboxStore.MailboxEvent) {
        val targets = lock.withLock {
            listeners.filter { it.username == event.username && it.mailbox.equals(event.mailbox, ignoreCase = true) }
        }
        for (t in targets) {
            t.listener(event)
        }
    }

    private fun toInfo(folder: FolderState, readOnly: Boolean): ImapMailboxInfo {
        val recentCount = folder.messages.count { "\\Recent" in it.flags }
        val firstUnseen = folder.messages.indexOfFirst { "\\Seen" !in it.flags }
        return ImapMailboxInfo(
            name = folder.name,
            delimiter = "/",
            exists = folder.messages.size,
            recent = recentCount,
            unseen = if (firstUnseen >= 0) firstUnseen + 1 else null,
            uidValidity = folder.uidValidity,
            uidNext = folder.uidNext,
            readOnly = readOnly
        )
    }

    private fun matchesImapPattern(name: String, pattern: String): Boolean {
        val regexStr = buildString {
            append('^')
            for (ch in pattern) {
                when (ch) {
                    '*' -> append(".*")
                    '%' -> append("[^/]*")
                    '.', '?', '+', '(', ')', '[', ']', '{', '}', '^', '$', '|', '\\' -> append('\\').append(ch)
                    else -> append(ch)
                }
            }
            append('$')
        }
        return Regex(regexStr, RegexOption.IGNORE_CASE).matches(name)
    }
}
