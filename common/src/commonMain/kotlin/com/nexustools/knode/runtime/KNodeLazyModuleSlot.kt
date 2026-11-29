package com.nexustools.knode.runtime

import kotlin.concurrent.Volatile

/**
 * Thread-safe double-checked lazy slot for a built-in module instance.
 */
class KNodeLazyModuleSlot<T : KNodeBuiltinModule>(
    val moduleId: KNodeModuleId,
    private val loader: () -> T
) {
    private val lock = KNodePlatformLock()

    @Volatile
    private var cached: T? = null

    val isLoaded: Boolean
        get() = cached != null

    fun get(): T {
        val current = cached
        if (current != null) return current
        return lock.withLock {
            val doubleChecked = cached
            if (doubleChecked != null) return@withLock doubleChecked
            val created = loader()
            cached = created
            created
        }
    }

    fun reset() {
        lock.withLock {
            cached = null
        }
    }
}
