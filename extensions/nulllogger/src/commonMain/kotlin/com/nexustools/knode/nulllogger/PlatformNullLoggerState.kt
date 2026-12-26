package com.nexustools.knode.nulllogger

/**
 * Platform-backed global registry and configuration state for [NullLogger] and [NullLoggerBackendSelector].
 */
internal expect object PlatformNullLoggerState {
    fun getEnv(name: String): String?

    fun getConfiguredMinLevel(): LoggerLevel?
    fun setConfiguredMinLevel(level: LoggerLevel?)

    fun getConfiguredImpl(): String?
    fun getConfiguredNoColor(): Boolean?
    fun getConfiguredTagMode(): NullLoggerFormat.TagMode?

    fun configure(
        minLevel: LoggerLevel?,
        impl: String?,
        noColor: Boolean?,
        tagMode: NullLoggerFormat.TagMode?
    )

    fun reset()

    fun getOrInitActiveBackend(resolver: () -> NullLoggerBackend): NullLoggerBackend
    fun setActiveBackend(backend: NullLoggerBackend)

    fun getExitHandler(): (Int) -> Nothing
    fun setExitHandler(handler: (Int) -> Nothing)

    fun addRelay(relay: NullLoggerRelay)
    fun removeRelay(relay: NullLoggerRelay)
    fun clearRelays()
    fun snapshotRelays(): List<NullLoggerRelay>

    fun registerBackend(
        id: String,
        factory: () -> NullLoggerBackend,
        builtinsRegistrar: (MutableMap<String, () -> NullLoggerBackend>) -> Unit
    )

    fun registeredBackendIds(
        builtinsRegistrar: (MutableMap<String, () -> NullLoggerBackend>) -> Unit
    ): Set<String>

    fun findBackendFactory(
        id: String,
        builtinsRegistrar: (MutableMap<String, () -> NullLoggerBackend>) -> Unit
    ): (() -> NullLoggerBackend)?

    fun resetBackendRegistry()
}
