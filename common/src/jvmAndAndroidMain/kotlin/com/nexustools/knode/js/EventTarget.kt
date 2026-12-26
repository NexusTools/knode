package com.nexustools.knode.js

import com.nexustools.knode.events.KNodeEvent
import com.nexustools.knode.events.KNodeEventTarget

actual open class EventTarget internal constructor(
    internal val targetDelegate: KNodeEventTarget
) {
    private class ListenerEntry(
        val ktListener: (Event) -> Unit,
        val delegateListener: (KNodeEvent) -> Unit
    )

    private val entries = mutableListOf<ListenerEntry>()

    actual constructor() : this(KNodeEventTarget())

    actual fun addEventListener(
        type: String,
        listener: (Event) -> Unit,
        once: Boolean,
        signal: AbortSignal?
    ) {
        val wrapper: (KNodeEvent) -> Unit = { kEvent ->
            listener(Event(kEvent))
        }
        synchronizedIfNeeded {
            entries.add(ListenerEntry(listener, wrapper))
        }
        targetDelegate.addEventListener(type, wrapper, once, signal?.signalDelegate)
    }

    actual fun removeEventListener(type: String, listener: (Event) -> Unit) {
        val wrapper = synchronizedIfNeeded {
            val idx = entries.indexOfFirst { it.ktListener === listener }
            if (idx >= 0) entries.removeAt(idx).delegateListener else null
        } ?: return
        targetDelegate.removeEventListener(type, wrapper)
    }

    actual fun dispatchEvent(event: Event): Boolean =
        targetDelegate.dispatchEvent(event.delegate)

    private inline fun <T> synchronizedIfNeeded(block: () -> T): T = synchronized(entries, block)
}
