package com.nexustools.knode.modules.vm

import com.nexustools.knode.api.KNodeVmContext
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Isolated VM sandbox execution context backing `vm.createContext` / `vm.Context`.
 */
open class Context(
    initialSandbox: Map<String, Any?> = emptyMap()
) : KNodeVmContext {
    private val lock = KNodePlatformLock()
    private val bindings = linkedMapOf<String, Any?>().apply {
        putAll(initialSandbox)
    }

    override fun get(key: String): Any? = lock.withLock { bindings[key] }

    override fun set(key: String, value: Any?) {
        lock.withLock {
            bindings[key] = value
        }
    }

    override fun snapshot(): Map<String, Any?> = lock.withLock { bindings.toMap() }

    fun keys(): Set<String> = lock.withLock { bindings.keys.toSet() }

    fun remove(key: String): Any? = lock.withLock { bindings.remove(key) }
}
