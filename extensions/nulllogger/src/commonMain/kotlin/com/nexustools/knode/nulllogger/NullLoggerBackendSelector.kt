package com.nexustools.knode.nulllogger

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Registry and selector resolving [NullLoggerBackend] implementations in priority order:
 * 1. Explicit `LOGGER_IMPL` / configured backend ID (throws [KNodeException] if unknown).
 * 2. [SilentLoggerBackend] when minimum level is [LoggerLevel.SILENT].
 * 3. Platform-native default backend via [PlatformNullLoggerBackends].
 */
object NullLoggerBackendSelector {
    private val lock = KNodePlatformLock()
    private val factories = linkedMapOf<String, () -> NullLoggerBackend>()
    private var builtinsRegistered = false

    fun registerBackend(id: String, factory: () -> NullLoggerBackend) {
        if (id.isBlank()) {
            throw KNodeException("NullLogger backend id must not be blank", code = "ERR_INVALID_ARG_VALUE")
        }
        lock.withLock {
            ensureBuiltinsLocked()
            factories[id] = factory
        }
    }

    fun registeredIds(): Set<String> = lock.withLock {
        ensureBuiltinsLocked()
        factories.keys.toSet()
    }

    internal fun select(
        requestedImpl: String?,
        minLevel: LoggerLevel,
        noColor: Boolean,
        format: NullLoggerFormat
    ): NullLoggerBackend {
        val factory = lock.withLock {
            ensureBuiltinsLocked()
            if (!requestedImpl.isNullOrEmpty()) {
                factories[requestedImpl]
                    ?: throw KNodeException(
                        message = "Unknown NullLogger backend '$requestedImpl'; registered: ${factories.keys.joinToString(", ")}",
                        code = "ERR_UNKNOWN_LOGGER_BACKEND"
                    )
            } else {
                null
            }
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
        lock.withLock {
            factories.clear()
            builtinsRegistered = false
        }
    }

    private fun ensureBuiltinsLocked() {
        if (builtinsRegistered) return
        builtinsRegistered = true
        factories[SilentLoggerBackend.ID] = { SilentLoggerBackend() }
        factories[TextLoggerBackend.ID] = { TextLoggerBackend(format = NullLogger.currentFormat()) }
        factories[AnsiConsoleLoggerBackend.ID] = { AnsiConsoleLoggerBackend(format = NullLogger.currentFormat()) }
        PlatformNullLoggerBackends.registerPlatformBackends(factories) { NullLogger.currentFormat() }
    }
}
