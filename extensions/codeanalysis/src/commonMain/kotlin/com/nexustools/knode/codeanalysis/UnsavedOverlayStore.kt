package com.nexustools.knode.codeanalysis

import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Thread-safe store managing unsaved in-memory document overlays keyed by normalized URI.
 */
class UnsavedOverlayStore {
    /**
     * Snapshot entry stored for an open or virtual document overlay.
     */
    data class Entry(
        val uri: String,
        val languageId: String?,
        val text: String,
        val version: Int,
        val contentHash: String,
        val isDirty: Boolean
    )

    private val lock = KNodePlatformLock()
    private val entries = LinkedHashMap<String, Entry>()

    fun put(
        uri: String,
        text: String,
        contentHash: String,
        languageId: String? = null,
        isDirty: Boolean = true
    ): Entry = lock.withLock {
        val existing = entries[uri]
        val nextVersion = if (existing != null) existing.version + 1 else 1
        val resolvedLang = languageId ?: existing?.languageId
        val entry = Entry(
            uri = uri,
            languageId = resolvedLang,
            text = text,
            version = nextVersion,
            contentHash = contentHash,
            isDirty = isDirty
        )
        entries[uri] = entry
        entry
    }

    fun get(uri: String): Entry? = lock.withLock { entries[uri] }

    fun contains(uri: String): Boolean = lock.withLock { uri in entries }

    fun remove(uri: String): Entry? = lock.withLock { entries.remove(uri) }

    fun allEntries(): List<Entry> = lock.withLock { entries.values.toList() }

    fun uris(): Set<String> = lock.withLock { entries.keys.toSet() }

    fun clear() {
        lock.withLock { entries.clear() }
    }
}
