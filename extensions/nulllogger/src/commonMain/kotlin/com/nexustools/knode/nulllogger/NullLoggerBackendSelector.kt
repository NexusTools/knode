package com.nexustools.knode.nulllogger

import com.nexustools.knode.exception.KNodeException

/**
 * Registry and selector resolving [NullLoggerBackend] implementations in priority order:
 * 1. Explicit `LOGGER_IMPL` / configured backend ID (throws [KNodeException] if unknown).
 * 2. [SilentLoggerBackend] when minimum level is [LoggerLevel.SILENT].
 * 3. Platform-native default backend via [PlatformNullLoggerBackends].
 */
object NullLoggerBackendSelector {
    private val registerBuiltins: (MutableMap<String, () -> NullLoggerBackend>) -> Unit = { factories ->
        factories[SilentLoggerBackend.ID] = { SilentLoggerBackend() }
        factories[TextLoggerBackend.ID] = { TextLoggerBackend(format = NullLogger.currentFormat()) }
        factories[AnsiConsoleLoggerBackend.ID] = { AnsiConsoleLoggerBackend(format = NullLogger.currentFormat()) }
        factories[MemoryLoggerBackend.ID] = { MemoryLoggerBackend(format = NullLogger.currentFormat()) }
        PlatformNullLoggerBackends.registerPlatformBackends(factories) { NullLogger.currentFormat() }
    }

    fun registerBackend(id: String, factory: () -> NullLoggerBackend) {
        if (id.isBlank()) {
            throw KNodeException("NullLogger backend id must not be blank", code = "ERR_INVALID_ARG_VALUE")
        }
        PlatformNullLoggerState.registerBackend(id, factory, registerBuiltins)
    }

    fun registeredIds(): Set<String> = PlatformNullLoggerState.registeredBackendIds(registerBuiltins)

    internal fun select(
        requestedImpl: String?,
        minLevel: LoggerLevel,
        noColor: Boolean,
        format: NullLoggerFormat
    ): NullLoggerBackend {
        val factory = if (!requestedImpl.isNullOrEmpty()) {
            PlatformNullLoggerState.findBackendFactory(requestedImpl, registerBuiltins)
                ?: throw KNodeException(
                    message = "Unknown NullLogger backend '$requestedImpl'; registered: ${registeredIds().joinToString(", ")}",
                    code = "ERR_UNKNOWN_LOGGER_BACKEND"
                )
        } else {
            null
        }
        if (factory != null) {
            return factory()
        }
        if (minLevel == LoggerLevel.SILENT) {
            return SilentLoggerBackend()
        }
        return PlatformNullLoggerBackends.defaultBackend(noColor = noColor, format = format)
    }

    internal fun resetDefaults() {
        PlatformNullLoggerState.resetBackendRegistry()
    }
}
