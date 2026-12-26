package com.nexustools.knode.nulllogger

import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Thread-safe bounded ring buffer implementing [NullLoggerRelay] with sequence cursoring,
 * severity/scope/text filtering, and listener notifications.
 */
class NullLoggerMemoryBuffer(
    capacity: Int = 2_000,
    override val minLevel: LoggerLevel? = null
) : NullLoggerRelay {
    val capacity: Int = capacity.coerceAtLeast(1)

    private val lock = KNodePlatformLock()
    private val entries = ArrayDeque<NullLoggerEntry>()
    private val listeners = mutableListOf<(NullLoggerEntry) -> Unit>()
    private var nextSequence: Long = 1L

    val size: Int
        get() = lock.withLock { entries.size }

    fun onEntry(listener: (NullLoggerEntry) -> Unit): () -> Unit {
        lock.withLock {
            listeners.add(listener)
        }
        return {
            lock.withLock {
                listeners.remove(listener)
            }
        }
    }

    fun append(entry: NullLoggerEntry): NullLoggerEntry {
        val (assigned, snapshotListeners) = lock.withLock {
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
            resolved to listeners.toList()
        }
        for (listener in snapshotListeners) {
            listener(assigned)
        }
        return assigned
    }

    override fun onLog(entry: NullLoggerEntry) {
        append(entry)
    }

    fun snapshot(): List<NullLoggerEntry> = lock.withLock {
        entries.toList()
    }

    fun tail(limit: Int): List<NullLoggerEntry> = lock.withLock {
        if (limit <= 0 || entries.isEmpty()) return@withLock emptyList()
        val count = minOf(limit, entries.size)
        val start = entries.size - count
        val out = ArrayList<NullLoggerEntry>(count)
        for (i in start until entries.size) {
            out.add(entries[i])
        }
        out
    }

    fun since(afterSequence: Long, limit: Int = capacity): List<NullLoggerEntry> = lock.withLock {
        if (limit <= 0 || entries.isEmpty()) return@withLock emptyList()
        val out = ArrayList<NullLoggerEntry>()
        for (entry in entries) {
            if (entry.sequence > afterSequence) {
                out.add(entry)
                if (out.size >= limit) break
            }
        }
        out
    }

    fun filter(
        minimumLevel: LoggerLevel = LoggerLevel.GEARS,
        scopeQuery: String = "",
        searchQuery: String = ""
    ): List<NullLoggerEntry> = lock.withLock {
        val scopeNeedle = scopeQuery.trim()
        val searchNeedle = searchQuery.trim()
        entries.filter { entry ->
            matchesFilter(entry, minimumLevel, scopeNeedle, searchNeedle)
        }
    }

    fun clear() {
        lock.withLock {
            entries.clear()
        }
    }

    fun exportText(
        minimumLevel: LoggerLevel = LoggerLevel.GEARS,
        scopeQuery: String = "",
        searchQuery: String = ""
    ): String = filter(minimumLevel, scopeQuery, searchQuery).joinToString("\n") { it.formatLine() }

    private fun matchesFilter(
        entry: NullLoggerEntry,
        minimumLevel: LoggerLevel,
        scopeNeedle: String,
        searchNeedle: String
    ): Boolean {
        if (entry.level.value < minimumLevel.value) return false
        if (scopeNeedle.isNotEmpty()) {
            val scopeMatch = entry.sourceLabel().contains(scopeNeedle, ignoreCase = true) ||
                entry.scopes.any { it.contains(scopeNeedle, ignoreCase = true) } ||
                entry.rawScopes.any { it.contains(scopeNeedle, ignoreCase = true) }
            if (!scopeMatch) return false
        }
        if (searchNeedle.isNotEmpty()) {
            val textMatch = entry.message.contains(searchNeedle, ignoreCase = true) ||
                entry.sourceLabel().contains(searchNeedle, ignoreCase = true) ||
                entry.scopes.any { it.contains(searchNeedle, ignoreCase = true) } ||
                entry.level.levelLabel().contains(searchNeedle, ignoreCase = true) ||
                entry.level.name.contains(searchNeedle, ignoreCase = true) ||
                entry.renderedLine.contains(searchNeedle, ignoreCase = true)
            if (!textMatch) return false
        }
        return true
    }
}
