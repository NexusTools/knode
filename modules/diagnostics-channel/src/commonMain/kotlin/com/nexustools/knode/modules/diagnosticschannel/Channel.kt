package com.nexustools.knode.modules.diagnosticschannel

import com.nexustools.knode.api.KNodeDiagnosticsChannel
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Named diagnostic publish/subscribe channel created by `diagnostics_channel.channel`.
 */
class Channel internal constructor(
    override val name: String
) : KNodeDiagnosticsChannel {
    private val lock = KNodePlatformLock()
    private val subscribers = mutableListOf<(message: Any?, name: String) -> Unit>()

    override val hasSubscribers: Boolean
        get() = lock.withLock { subscribers.isNotEmpty() }

    override fun publish(message: Any?) {
        val snapshot = lock.withLock {
            if (subscribers.isEmpty()) emptyList() else subscribers.toList()
        }
        for (sub in snapshot) {
            sub(message, name)
        }
    }

    override fun subscribe(onMessage: (message: Any?, name: String) -> Unit): KNodeDisposable {
        lock.withLock {
            subscribers.add(onMessage)
        }
        return object : KNodeDisposable {
            override var isDisposed: Boolean = false
            override fun dispose() {
                lock.withLock {
                    if (!isDisposed) {
                        isDisposed = true
                        subscribers.remove(onMessage)
                    }
                }
            }
        }
    }

    fun unsubscribe(onMessage: (message: Any?, name: String) -> Unit): Boolean =
        lock.withLock { subscribers.remove(onMessage) }
}
