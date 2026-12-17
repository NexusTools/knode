package com.nexustools.knode.daemon

import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.CompletableDeferred

/**
 * Thread-safe pending-reply and event-listener registry shared by native/system and Node.js
 * [DaemonIpcTransport] implementations.
 */
internal class DaemonIpcPendingRegistry(
    private val lock: KNodePlatformLock
) {
    private val pendingReplies = linkedMapOf<Long, CompletableDeferred<DaemonIpcResponse>>()
    private val eventListeners = mutableListOf<(DaemonIpcEvent) -> Unit>()

    fun registerPending(requestId: Long): CompletableDeferred<DaemonIpcResponse> {
        val deferred = CompletableDeferred<DaemonIpcResponse>()
        lock.withLock {
            pendingReplies[requestId] = deferred
        }
        return deferred
    }

    fun removePending(requestId: Long) {
        lock.withLock {
            pendingReplies.remove(requestId)
        }
    }

    fun completePending(replyId: Long, response: DaemonIpcResponse) {
        val deferred = lock.withLock { pendingReplies.remove(replyId) }
        deferred?.complete(response)
    }

    fun failAllPending(reason: String) {
        val entries = lock.withLock {
            val copy = pendingReplies.entries.map { it.key to it.value }
            pendingReplies.clear()
            copy
        }
        for ((id, deferred) in entries) {
            if (!deferred.isCompleted) {
                deferred.complete(DaemonIpcResponse.error(id, reason))
            }
        }
    }

    fun addEventListener(listener: (DaemonIpcEvent) -> Unit): () -> Unit {
        lock.withLock {
            eventListeners.add(listener)
        }
        return {
            lock.withLock {
                eventListeners.remove(listener)
            }
        }
    }

    fun dispatchEvent(event: DaemonIpcEvent) {
        val snapshot = lock.withLock { eventListeners.toList() }
        for (listener in snapshot) {
            listener(event)
        }
    }

    fun clearEventListeners() {
        lock.withLock {
            eventListeners.clear()
        }
    }
}
