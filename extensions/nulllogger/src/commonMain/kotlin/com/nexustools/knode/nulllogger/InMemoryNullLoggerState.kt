package com.nexustools.knode.nulllogger

import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.runtime.KNodeProcess

/**
 * Shared in-memory global state store for targets without cross-bundle JS global anchoring.
 */
internal class InMemoryNullLoggerState {
    private val lock = KNodePlatformLock()

    private var configuredMinLevel: LoggerLevel? = null
    private var configuredImpl: String? = null
    private var configuredNoColor: Boolean? = null
    private var configuredTagMode: NullLoggerFormat.TagMode? = null
    private var activeBackend: NullLoggerBackend? = null
    private var explicitlyAssignedBackend: Boolean = false
    private val relays = linkedSetOf<NullLoggerRelay>()
    private var exitHandler: (Int) -> Nothing = { code -> KNodeProcess.exit(code) }

    private val backendFactories = linkedMapOf<String, () -> NullLoggerBackend>()
    private var builtinsRegistered: Boolean = false

    fun getEnv(name: String): String? = KNodeProcess.env[name]

    fun getConfiguredMinLevel(): LoggerLevel? = lock.withLock { configuredMinLevel }

    fun setConfiguredMinLevel(level: LoggerLevel?) {
        lock.withLock {
            configuredMinLevel = level
            if (!explicitlyAssignedBackend) {
                if (activeBackend is SilentLoggerBackend && level != LoggerLevel.SILENT) {
                    activeBackend = null
                } else if (activeBackend != null && activeBackend !is SilentLoggerBackend && level == LoggerLevel.SILENT) {
                    activeBackend = null
                }
            }
        }
    }

    fun getConfiguredImpl(): String? = lock.withLock { configuredImpl }

    fun getConfiguredNoColor(): Boolean? = lock.withLock { configuredNoColor }

    fun getConfiguredTagMode(): NullLoggerFormat.TagMode? = lock.withLock { configuredTagMode }

    fun configure(
        minLevel: LoggerLevel?,
        impl: String?,
        noColor: Boolean?,
        tagMode: NullLoggerFormat.TagMode?
    ) {
        lock.withLock {
            if (minLevel != null) configuredMinLevel = minLevel
            if (impl != null) configuredImpl = impl
            if (noColor != null) configuredNoColor = noColor
            if (tagMode != null) configuredTagMode = tagMode
            activeBackend = null
            explicitlyAssignedBackend = false
        }
    }

    fun reset() {
        lock.withLock {
            configuredMinLevel = null
            configuredImpl = null
            configuredNoColor = null
            configuredTagMode = null
            activeBackend = null
            explicitlyAssignedBackend = false
            relays.clear()
            exitHandler = { code -> KNodeProcess.exit(code) }
        }
    }

    fun getOrInitActiveBackend(resolver: () -> NullLoggerBackend): NullLoggerBackend {
        val existing = lock.withLock { activeBackend }
        if (existing != null) return existing
        val resolved = resolver()
        return lock.withLock {
            activeBackend ?: resolved.also {
                activeBackend = it
                explicitlyAssignedBackend = false
            }
        }
    }

    fun setActiveBackend(backend: NullLoggerBackend) {
        lock.withLock {
            activeBackend = backend
            explicitlyAssignedBackend = true
        }
    }

    fun getExitHandler(): (Int) -> Nothing = lock.withLock { exitHandler }

    fun setExitHandler(handler: (Int) -> Nothing) {
        lock.withLock {
            exitHandler = handler
        }
    }

    fun addRelay(relay: NullLoggerRelay) {
        lock.withLock {
            relays.add(relay)
        }
    }

    fun removeRelay(relay: NullLoggerRelay) {
        lock.withLock {
            relays.remove(relay)
        }
    }

    fun clearRelays() {
        lock.withLock {
            relays.clear()
        }
    }

    fun snapshotRelays(): List<NullLoggerRelay> = lock.withLock {
        if (relays.isEmpty()) emptyList() else relays.toList()
    }

    fun registerBackend(
        id: String,
        factory: () -> NullLoggerBackend,
        builtinsRegistrar: (MutableMap<String, () -> NullLoggerBackend>) -> Unit
    ) {
        lock.withLock {
            ensureBuiltinsLocked(builtinsRegistrar)
            backendFactories[id] = factory
        }
    }

    fun registeredBackendIds(
        builtinsRegistrar: (MutableMap<String, () -> NullLoggerBackend>) -> Unit
    ): Set<String> = lock.withLock {
        ensureBuiltinsLocked(builtinsRegistrar)
        backendFactories.keys.toSet()
    }

    fun findBackendFactory(
        id: String,
        builtinsRegistrar: (MutableMap<String, () -> NullLoggerBackend>) -> Unit
    ): (() -> NullLoggerBackend)? = lock.withLock {
        ensureBuiltinsLocked(builtinsRegistrar)
        backendFactories[id]
    }

    fun resetBackendRegistry() {
        lock.withLock {
            backendFactories.clear()
            builtinsRegistered = false
        }
    }

    private fun ensureBuiltinsLocked(
        builtinsRegistrar: (MutableMap<String, () -> NullLoggerBackend>) -> Unit
    ) {
        if (builtinsRegistered) return
        builtinsRegistered = true
        builtinsRegistrar(backendFactories)
    }
}
