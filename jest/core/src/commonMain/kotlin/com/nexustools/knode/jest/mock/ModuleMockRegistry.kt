package com.nexustools.knode.jest.mock

import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Tracks module mocks registered via `jest.mock` / `jest.doMock` / `jest.unmock` /
 * `jest.resetModules` and integrates with [KNodeModuleRegistry] for built-in `knode` modules.
 */
class ModuleMockRegistry {
    private class MockEntry(
        val factory: (() -> Any?)?,
        var cachedInstance: Any? = null,
        var evaluated: Boolean = false
    )

    private val lock = KNodePlatformLock()
    private val mockEntries = linkedMapOf<String, MockEntry>()
    private val originalKNodeModules = linkedMapOf<KNodeModuleId, KNodeBuiltinModule?>()
    private val activeCache = linkedMapOf<String, Any?>()

    fun mock(moduleId: String, factory: (() -> Any?)? = null) {
        val canonical = normalizeId(moduleId)
        val builtInId = KNodeModuleId.fromSpecifier(moduleId)
        lock.withLock {
            if (builtInId != null && !originalKNodeModules.containsKey(builtInId)) {
                originalKNodeModules[builtInId] = KNodeModuleRegistry.getOrNull(builtInId)
            }
            mockEntries[canonical] = MockEntry(factory = factory)
            activeCache.remove(canonical)
        }
        if (builtInId != null && factory != null) {
            val created = factory()
            lock.withLock {
                mockEntries[canonical]?.apply {
                    cachedInstance = created
                    evaluated = true
                }
                activeCache[canonical] = created
            }
            if (created is KNodeBuiltinModule) {
                KNodeModuleRegistry.registerInstance(builtInId, created)
            }
        }
    }

    fun unmock(moduleId: String) {
        val canonical = normalizeId(moduleId)
        val builtInId = KNodeModuleId.fromSpecifier(moduleId)
        val restored = lock.withLock {
            mockEntries.remove(canonical)
            activeCache.remove(canonical)
            if (builtInId != null) originalKNodeModules.remove(builtInId) else null
        }
        if (builtInId != null) {
            if (restored != null) {
                KNodeModuleRegistry.registerInstance(builtInId, restored)
            }
        }
    }

    fun isMocked(moduleId: String): Boolean = lock.withLock {
        mockEntries.containsKey(normalizeId(moduleId))
    }

    fun requireMock(moduleId: String): Any? {
        val canonical = normalizeId(moduleId)
        val entry = lock.withLock { mockEntries[canonical] }
        if (entry != null) {
            val cached = lock.withLock {
                if (entry.evaluated) true to entry.cachedInstance else false to null
            }
            if (cached.first) return cached.second
            val created = entry.factory?.invoke()
            lock.withLock {
                entry.cachedInstance = created
                entry.evaluated = true
                activeCache[canonical] = created
            }
            return created
        }
        return requireActual(moduleId)
    }

    fun requireActual(moduleId: String): Any? {
        val builtInId = KNodeModuleId.fromSpecifier(moduleId)
        if (builtInId != null) {
            val original = lock.withLock { originalKNodeModules[builtInId] }
            if (original != null) return original
            return KNodeModuleRegistry.getOrNull(builtInId)
        }
        return lock.withLock { activeCache[normalizeId(moduleId)] }
    }

    fun resetModules() {
        val toRestore = lock.withLock {
            activeCache.clear()
            for (entry in mockEntries.values) {
                entry.evaluated = false
                entry.cachedInstance = null
            }
            val copy = originalKNodeModules.toMap()
            originalKNodeModules.clear()
            copy
        }
        for ((id, mod) in toRestore) {
            if (mod != null) {
                KNodeModuleRegistry.registerInstance(id, mod)
            }
        }
    }

    fun isolateModules(block: () -> Unit) {
        val savedCache = lock.withLock { activeCache.toMap() }
        try {
            lock.withLock {
                activeCache.clear()
                for (entry in mockEntries.values) {
                    entry.evaluated = false
                    entry.cachedInstance = null
                }
            }
            block()
        } finally {
            lock.withLock {
                activeCache.clear()
                activeCache.putAll(savedCache)
            }
        }
    }

    private fun normalizeId(moduleId: String): String {
        val trimmed = moduleId.trim()
        return KNodeModuleId.fromSpecifier(trimmed)?.specifier ?: trimmed
    }
}
