package com.nexustools.knode.modules.asynchooks

import com.nexustools.knode.api.KNodeAsyncLocalStorage
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * Async execution context store propagating across synchronous scopes, [KNodeEventLoop]
 * callbacks, [AsyncResource], and Kotlin coroutines via [AsyncContextElement].
 */
class AsyncLocalStorage<T> : KNodeAsyncLocalStorage<T> {
    private val lock = KNodePlatformLock()
    private var enabled: Boolean = true

    override fun <R> run(store: T, callback: () -> R): R {
        val prev = AsyncContextStoragePlatform.currentSnapshot()
        lock.withLock { enabled = true }
        val next = prev.withBinding(this, store)
        AsyncContextStoragePlatform.setSnapshot(next)
        return try {
            callback()
        } finally {
            AsyncContextStoragePlatform.setSnapshot(prev)
        }
    }

    suspend fun <R> runSuspending(store: T, block: suspend () -> R): R {
        val prev = AsyncContextStoragePlatform.currentSnapshot()
        lock.withLock { enabled = true }
        val next = prev.withBinding(this, store)
        AsyncContextStoragePlatform.setSnapshot(next)
        return try {
            withContext(AsyncContextElement(next)) {
                block()
            }
        } finally {
            AsyncContextStoragePlatform.setSnapshot(prev)
        }
    }

    override fun <R> exit(callback: () -> R): R {
        val prev = AsyncContextStoragePlatform.currentSnapshot()
        val next = prev.withoutBinding(this)
        AsyncContextStoragePlatform.setSnapshot(next)
        return try {
            callback()
        } finally {
            AsyncContextStoragePlatform.setSnapshot(prev)
        }
    }

    @Suppress("UNCHECKED_CAST")
    override fun getStore(): T? {
        if (!lock.withLock { enabled }) return null
        val snapshot = AsyncContextStoragePlatform.currentSnapshot()
        return snapshot.stores[this] as? T
    }

    @Suppress("UNCHECKED_CAST")
    suspend fun getStoreSuspending(): T? {
        if (!lock.withLock { enabled }) return null
        val ctxElement = coroutineContext[AsyncContextElement.Key]
        val snapshot = ctxElement?.snapshot ?: AsyncContextStoragePlatform.currentSnapshot()
        return snapshot.stores[this] as? T
    }

    override fun enterWith(store: T) {
        lock.withLock { enabled = true }
        val prev = AsyncContextStoragePlatform.currentSnapshot()
        AsyncContextStoragePlatform.setSnapshot(prev.withBinding(this, store))
    }

    override fun disable() {
        lock.withLock { enabled = false }
        val prev = AsyncContextStoragePlatform.currentSnapshot()
        AsyncContextStoragePlatform.setSnapshot(prev.withoutBinding(this))
    }

    fun asContextElement(store: T): AsyncContextElement {
        lock.withLock { enabled = true }
        val next = AsyncContextStoragePlatform.currentSnapshot().withBinding(this, store)
        return AsyncContextElement(next)
    }

    fun <R> bind(fn: () -> R): () -> R {
        val captured = AsyncContextStoragePlatform.currentSnapshot()
        return {
            val prev = AsyncContextStoragePlatform.currentSnapshot()
            AsyncContextStoragePlatform.setSnapshot(captured)
            try {
                fn()
            } finally {
                AsyncContextStoragePlatform.setSnapshot(prev)
            }
        }
    }

    companion object {
        fun snapshot(): () -> AsyncExecutionSnapshot {
            val captured = AsyncContextStoragePlatform.currentSnapshot()
            return { captured }
        }
    }
}
