package com.nexustools.knode.daemon

import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Thread-safe bounded ring buffer storing [DaemonLogEntry] items with severity, scope, and text filtering.
 */
class DaemonLogBuffer(
    capacity: Int = 2_000
) {
    val capacity: Int = capacity.coerceAtLeast(1)

    private val lock = KNodePlatformLock()
    private val entries = ArrayDeque<DaemonLogEntry>()
    private val appendListeners = mutableListOf<(DaemonLogEntry) -> Unit>()
    private var nextSequence: Long = 1L

    val size: Int
        get() = lock.withLock { entries.size }

    fun onAppend(listener: (DaemonLogEntry) -> Unit): () -> Unit {
        lock.withLock {
            appendListeners.add(listener)
        }
        return {
            lock.withLock {
                appendListeners.remove(listener)
            }
        }
    }

    fun append(
        level: DaemonLogLevel = DaemonLogLevel.INFO,
        source: String = "stdout",
        message: String,
        timestampMs: Long = 0L
    ): DaemonLogEntry {
        val (entry, listeners) = lock.withLock {
            val created = DaemonLogEntry(
                sequence = nextSequence++,
                timestampMs = timestampMs,
                level = level,
                source = source,
                message = message
            )
            if (entries.size >= capacity) {
                entries.removeFirst()
            }
            entries.addLast(created)
            created to appendListeners.toList()
        }
        for (listener in listeners) {
            listener(entry)
        }
        return entry
    }

    fun appendEntry(entry: DaemonLogEntry): DaemonLogEntry {
        val (assigned, listeners) = lock.withLock {
            val resolved = if (entry.sequence > 0L) {
                if (entry.sequence >= nextSequence) {
                    nextSequence = entry.sequence + 1L
                }
                entry
            } else {
                entry.copy(sequence = nextSequence++)
            }
            if (entries.size >= capacity) {
                entries.removeFirst()
            }
            entries.addLast(resolved)
            resolved to appendListeners.toList()
        }
        for (listener in listeners) {
            listener(assigned)
        }
        return assigned
    }

    fun snapshot(): List<DaemonLogEntry> = lock.withLock {
        entries.toList()
    }

    fun tail(limit: Int): List<DaemonLogEntry> = lock.withLock {
        if (limit <= 0 || entries.isEmpty()) return@withLock emptyList()
        val count = minOf(limit, entries.size)
        val start = entries.size - count
        val out = ArrayList<DaemonLogEntry>(count)
        for (i in start until entries.size) {
            out.add(entries[i])
        }
        out
    }

    fun filter(
        minimumLevel: DaemonLogLevel = DaemonLogLevel.TRACE,
        searchQuery: String = "",
        scopeQuery: String = ""
    ): List<DaemonLogEntry> = lock.withLock {
        val searchNeedle = searchQuery.trim()
        val scopeNeedle = scopeQuery.trim()
        entries.filter { entry ->
            matchesFilter(entry, minimumLevel, scopeNeedle, searchNeedle)
        }
    }

    fun since(
        afterSequence: Long,
        minimumLevel: DaemonLogLevel = DaemonLogLevel.TRACE,
        scopeQuery: String = "",
        searchQuery: String = "",
        limit: Int = capacity
    ): List<DaemonLogEntry> = lock.withLock {
        if (limit <= 0 || entries.isEmpty()) return@withLock emptyList()
        val scopeNeedle = scopeQuery.trim()
        val searchNeedle = searchQuery.trim()
        val out = ArrayList<DaemonLogEntry>()
        for (entry in entries) {
            if (entry.sequence > afterSequence && matchesFilter(entry, minimumLevel, scopeNeedle, searchNeedle)) {
                out.add(entry)
                if (out.size >= limit) break
            }
        }
        out
    }

    fun clear() {
        lock.withLock {
            entries.clear()
        }
    }

    fun exportText(
        minimumLevel: DaemonLogLevel = DaemonLogLevel.TRACE,
        searchQuery: String = "",
        scopeQuery: String = ""
    ): String = filter(
        minimumLevel = minimumLevel,
        searchQuery = searchQuery,
        scopeQuery = scopeQuery
    ).joinToString("\n") { it.formatLine() }

    private fun matchesFilter(
        entry: DaemonLogEntry,
        minimumLevel: DaemonLogLevel,
        scopeNeedle: String,
        searchNeedle: String
    ): Boolean {
        if (!entry.level.matchesMinimum(minimumLevel)) return false
        if (scopeNeedle.isNotEmpty()) {
            val scopeMatch = entry.source.contains(scopeNeedle, ignoreCase = true) ||
                entry.scopes.any { it.contains(scopeNeedle, ignoreCase = true) } ||
                entry.rawScopes.any { it.contains(scopeNeedle, ignoreCase = true) }
            if (!scopeMatch) return false
        }
        if (searchNeedle.isNotEmpty()) {
            val textMatch = entry.message.contains(searchNeedle, ignoreCase = true) ||
                entry.source.contains(searchNeedle, ignoreCase = true) ||
                entry.scopes.any { it.contains(searchNeedle, ignoreCase = true) } ||
                entry.level.label.contains(searchNeedle, ignoreCase = true) ||
                entry.loggerLevel.contains(searchNeedle, ignoreCase = true)
            if (!textMatch) return false
        }
        return true
    }
}
