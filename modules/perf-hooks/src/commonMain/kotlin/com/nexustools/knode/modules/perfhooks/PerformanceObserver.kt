package com.nexustools.knode.modules.perfhooks

import com.nexustools.knode.api.KNodePerformanceObserver
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodePerformanceEntry
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Observer receiving batched [KNodePerformanceEntry] deliveries on [KNodeEventLoop] microtasks.
 */
class PerformanceObserver(
    private val performance: Performance,
    private val callback: (List<KNodePerformanceEntry>) -> Unit
) : KNodePerformanceObserver {
    private val lock = KNodePlatformLock()
    private val observedTypes = linkedSetOf<String>()
    private val pendingEntries = mutableListOf<KNodePerformanceEntry>()
    private var flushScheduled: Boolean = false
    private var disposedFlag: Boolean = false

    override val isDisposed: Boolean
        get() = lock.withLock { disposedFlag }

    override fun observe(entryTypes: List<String>) {
        if (entryTypes.isEmpty()) {
            throw KNodeException(
                message = "PerformanceObserver.observe requires at least one entryType",
                code = "ERR_INVALID_ARG_VALUE"
            )
        }
        lock.withLock {
            disposedFlag = false
            observedTypes.clear()
            observedTypes.addAll(entryTypes)
        }
        performance.registerObserver(this)
    }

    override fun disconnect() {
        lock.withLock {
            disposedFlag = true
            observedTypes.clear()
            pendingEntries.clear()
            flushScheduled = false
        }
        performance.unregisterObserver(this)
    }

    override fun dispose() {
        disconnect()
    }

    internal fun watches(entryType: String): Boolean = lock.withLock {
        !disposedFlag && entryType in observedTypes
    }

    internal fun enqueue(entry: KNodePerformanceEntry, loop: KNodeEventLoop) {
        val shouldSchedule = lock.withLock {
            if (disposedFlag || entry.entryType !in observedTypes) return@withLock false
            pendingEntries.add(entry)
            if (!flushScheduled) {
                flushScheduled = true
                true
            } else {
                false
            }
        }
        if (shouldSchedule) {
            loop.enqueueMicrotask {
                val batch = lock.withLock {
                    flushScheduled = false
                    if (disposedFlag || pendingEntries.isEmpty()) {
                        pendingEntries.clear()
                        emptyList()
                    } else {
                        val copy = pendingEntries.toList()
                        pendingEntries.clear()
                        copy
                    }
                }
                if (batch.isNotEmpty()) {
                    callback(batch)
                }
            }
        }
    }
}
