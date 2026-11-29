package com.nexustools.knode.events

import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Web/Node-compatible `EventTarget` base class supporting `once` and abort-signal listener cleanup.
 */
open class KNodeEventTarget {
    private class Entry(
        val listener: (KNodeEvent) -> Unit,
        val once: Boolean,
        var abortDisposable: KNodeDisposable? = null
    )

    private val lock = KNodePlatformLock()
    private val listeners = linkedMapOf<String, MutableList<Entry>>()

    fun addEventListener(
        type: String,
        listener: (KNodeEvent) -> Unit,
        once: Boolean = false,
        signal: KNodeAbortSignal? = null
    ) {
        if (signal != null && signal.aborted) return
        val entry = Entry(listener = listener, once = once)
        val added = lock.withLock {
            val list = listeners.getOrPut(type) { mutableListOf() }
            if (list.any { it.listener === listener }) {
                false
            } else {
                list.add(entry)
                true
            }
        }
        if (!added) return
        if (signal != null) {
            entry.abortDisposable = signal.addAbortListener {
                removeEventListener(type, listener)
            }
        }
    }

    fun removeEventListener(type: String, listener: (KNodeEvent) -> Unit) {
        val removed = lock.withLock {
            val list = listeners[type] ?: return@withLock null
            val idx = list.indexOfFirst { it.listener === listener }
            if (idx < 0) return@withLock null
            val entry = list.removeAt(idx)
            if (list.isEmpty()) listeners.remove(type)
            entry
        }
        removed?.abortDisposable?.dispose()
    }

    open fun dispatchEvent(event: KNodeEvent): Boolean {
        event.target = this
        event.currentTarget = this
        val snapshot = lock.withLock {
            listeners[event.type]?.toList() ?: emptyList()
        }
        for (entry in snapshot) {
            if (event.immediatePropagationStopped) break
            if (entry.once) {
                removeEventListener(event.type, entry.listener)
            }
            entry.listener(event)
        }
        return !event.defaultPrevented
    }
}
