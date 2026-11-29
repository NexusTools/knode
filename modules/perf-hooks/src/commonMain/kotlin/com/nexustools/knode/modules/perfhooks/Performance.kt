package com.nexustools.knode.modules.perfhooks

import com.nexustools.knode.api.KNodePerformance
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodePerformanceEntry
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * High-resolution `performance` timeline supporting `now()`, `timeOrigin`, `mark()`,
 * `measure()`, entry queries, and [PerformanceObserver] notifications.
 */
class Performance(
    private val loopProvider: () -> KNodeEventLoop = { KNodeEventLoop.current() }
) : KNodePerformance {
    private val lock = KNodePlatformLock()
    private val originNanos: Long = loopProvider().hook.monotonicNanos()
    override val timeOrigin: Double = loopProvider().hook.currentTimeMillis().toDouble()

    private val entries = mutableListOf<KNodePerformanceEntry>()
    private val observers = mutableListOf<PerformanceObserver>()

    override fun now(): Double {
        val elapsedNanos = (loopProvider().hook.monotonicNanos() - originNanos).coerceAtLeast(0L)
        return elapsedNanos.toDouble() / 1_000_000.0
    }

    override fun mark(name: String): KNodePerformanceEntry {
        val entry = KNodePerformanceEntry(
            name = name,
            entryType = "mark",
            startTime = now(),
            duration = 0.0
        )
        recordEntry(entry)
        return entry
    }

    override fun measure(name: String, startMark: String?, endMark: String?): KNodePerformanceEntry {
        val currentNow = now()
        val startTime = if (startMark == null) {
            0.0
        } else {
            findLatestMark(startMark)?.startTime
                ?: throw KNodeException(
                    message = "The '$startMark' performance mark has not been set",
                    code = "ERR_INVALID_PERFORMANCE_MARK"
                )
        }
        val endTime = if (endMark == null) {
            currentNow
        } else {
            findLatestMark(endMark)?.startTime
                ?: throw KNodeException(
                    message = "The '$endMark' performance mark has not been set",
                    code = "ERR_INVALID_PERFORMANCE_MARK"
                )
        }
        val entry = KNodePerformanceEntry(
            name = name,
            entryType = "measure",
            startTime = startTime,
            duration = endTime - startTime
        )
        recordEntry(entry)
        return entry
    }

    override fun clearMarks(name: String?) {
        lock.withLock {
            if (name == null) {
                entries.removeAll { it.entryType == "mark" }
            } else {
                entries.removeAll { it.entryType == "mark" && it.name == name }
            }
        }
    }

    override fun clearMeasures(name: String?) {
        lock.withLock {
            if (name == null) {
                entries.removeAll { it.entryType == "measure" }
            } else {
                entries.removeAll { it.entryType == "measure" && it.name == name }
            }
        }
    }

    override fun getEntries(): List<KNodePerformanceEntry> = lock.withLock {
        entries.toList()
    }

    override fun getEntriesByName(name: String, type: String?): List<KNodePerformanceEntry> = lock.withLock {
        entries.filter { it.name == name && (type == null || it.entryType == type) }
    }

    override fun getEntriesByType(type: String): List<KNodePerformanceEntry> = lock.withLock {
        entries.filter { it.entryType == type }
    }

    internal fun registerObserver(observer: PerformanceObserver) {
        lock.withLock {
            if (!observers.contains(observer)) {
                observers.add(observer)
            }
        }
    }

    internal fun unregisterObserver(observer: PerformanceObserver) {
        lock.withLock {
            observers.remove(observer)
        }
    }

    private fun findLatestMark(name: String): KNodePerformanceEntry? = lock.withLock {
        for (i in entries.size - 1 downTo 0) {
            val e = entries[i]
            if (e.entryType == "mark" && e.name == name) {
                return@withLock e
            }
        }
        null
    }

    private fun recordEntry(entry: KNodePerformanceEntry) {
        val matchingObservers = lock.withLock {
            entries.add(entry)
            observers.filter { it.watches(entry.entryType) }
        }
        if (matchingObservers.isNotEmpty()) {
            val activeLoop = loopProvider()
            for (observer in matchingObservers) {
                observer.enqueue(entry, activeLoop)
            }
        }
    }
}
