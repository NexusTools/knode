package com.nexustools.knode.nulllogger

internal actual object PlatformNullLoggerState {
    private val delegate = InMemoryNullLoggerState()

    actual fun getEnv(name: String): String? = delegate.getEnv(name)

    actual fun getConfiguredMinLevel(): LoggerLevel? = delegate.getConfiguredMinLevel()
    actual fun setConfiguredMinLevel(level: LoggerLevel?) = delegate.setConfiguredMinLevel(level)

    actual fun getConfiguredImpl(): String? = delegate.getConfiguredImpl()
    actual fun getConfiguredNoColor(): Boolean? = delegate.getConfiguredNoColor()
    actual fun getConfiguredTagMode(): NullLoggerFormat.TagMode? = delegate.getConfiguredTagMode()

    actual fun configure(
        minLevel: LoggerLevel?,
        impl: String?,
        noColor: Boolean?,
        tagMode: NullLoggerFormat.TagMode?
    ) = delegate.configure(minLevel, impl, noColor, tagMode)

    actual fun reset() = delegate.reset()

    actual fun getOrInitActiveBackend(resolver: () -> NullLoggerBackend): NullLoggerBackend =
        delegate.getOrInitActiveBackend(resolver)

    actual fun setActiveBackend(backend: NullLoggerBackend) = delegate.setActiveBackend(backend)

    actual fun getExitHandler(): (Int) -> Nothing = delegate.getExitHandler()
    actual fun setExitHandler(handler: (Int) -> Nothing) = delegate.setExitHandler(handler)

    actual fun addRelay(relay: NullLoggerRelay) = delegate.addRelay(relay)
    actual fun removeRelay(relay: NullLoggerRelay) = delegate.removeRelay(relay)
    actual fun clearRelays() = delegate.clearRelays()
    actual fun snapshotRelays(): List<NullLoggerRelay> = delegate.snapshotRelays()

    actual fun registerBackend(
        id: String,
        factory: () -> NullLoggerBackend,
        builtinsRegistrar: (MutableMap<String, () -> NullLoggerBackend>) -> Unit
    ) = delegate.registerBackend(id, factory, builtinsRegistrar)

    actual fun registeredBackendIds(
        builtinsRegistrar: (MutableMap<String, () -> NullLoggerBackend>) -> Unit
    ): Set<String> = delegate.registeredBackendIds(builtinsRegistrar)

    actual fun findBackendFactory(
        id: String,
        builtinsRegistrar: (MutableMap<String, () -> NullLoggerBackend>) -> Unit
    ): (() -> NullLoggerBackend)? = delegate.findBackendFactory(id, builtinsRegistrar)

    actual fun resetBackendRegistry() = delegate.resetBackendRegistry()
}
