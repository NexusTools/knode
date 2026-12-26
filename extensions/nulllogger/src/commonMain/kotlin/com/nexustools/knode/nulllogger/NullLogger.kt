package com.nexustools.knode.nulllogger

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Structured, scoped, multiplatform logger porting `@nexustools/nulllogger`.
 *
 * Scopes may use `"color:Name"` prefixes (e.g. `"cyan:HTTP"`, `"x2a:Cache"`), which are
 * parsed into [ColoredText] and rendered by color-capable backends.
 */
class NullLogger(vararg scopes: String) {
    private val lock = KNodePlatformLock()
    private val mutableScopes: MutableList<String> = scopes.toMutableList()
    private var cachedBackend: NullLoggerBackend? = null
    private var cachedParsedScopes: List<Any>? = null

    /**
     * Snapshot of the raw scope strings attached to this logger instance.
     */
    val scopes: List<String>
        get() = lock.withLock { mutableScopes.toList() }

    internal fun resolveParsedScopes(backend: NullLoggerBackend): List<Any> = lock.withLock {
        val cached = cachedParsedScopes
        if (cached != null && cachedBackend === backend) {
            cached
        } else {
            val parsed = NullLoggerFormat.parseScopes(mutableScopes)
            cachedBackend = backend
            cachedParsedScopes = parsed
            parsed
        }
    }

    fun gears(vararg messages: Any?): NullLogger {
        log(LoggerLevel.GEARS, this, messages.toList())
        return this
    }

    fun debugging(vararg messages: Any?): NullLogger {
        log(LoggerLevel.DEBUGGING, this, messages.toList())
        return this
    }

    fun debug(vararg messages: Any?): NullLogger {
        log(LoggerLevel.DEBUGGING, this, messages.toList())
        return this
    }

    fun performance(vararg messages: Any?): NullLogger {
        log(LoggerLevel.PERFORMANCE, this, messages.toList())
        return this
    }

    fun perf(vararg messages: Any?): NullLogger {
        log(LoggerLevel.PERFORMANCE, this, messages.toList())
        return this
    }

    fun information(vararg messages: Any?): NullLogger {
        log(LoggerLevel.INFORMATION, this, messages.toList())
        return this
    }

    fun info(vararg messages: Any?): NullLogger {
        log(LoggerLevel.INFORMATION, this, messages.toList())
        return this
    }

    fun warning(vararg messages: Any?): NullLogger {
        log(LoggerLevel.WARNING, this, messages.toList())
        return this
    }

    fun warn(vararg messages: Any?): NullLogger {
        log(LoggerLevel.WARNING, this, messages.toList())
        return this
    }

    fun error(vararg messages: Any?): NullLogger {
        log(LoggerLevel.ERROR, this, messages.toList())
        return this
    }

    fun fatal(vararg messages: Any?): Nothing {
        log(LoggerLevel.FATAL, this, messages.toList())
        exitHandler(1)
    }

    /**
     * Measures synchronous execution of [block] under a child scope named [name].
     */
    fun timer(name: String, block: (NullLogger) -> Unit): NullLogger {
        val child = extend(name)
        log(LoggerLevel.TIMER, child, listOf("Running function", name))
        val startNanos = KNodeEventLoop.current().hook.monotonicNanos()
        try {
            block(child)
        } catch (err: Throwable) {
            log(LoggerLevel.ERROR, child, listOf("Function", name, "errored:", err))
            throw err
        } finally {
            val elapsedMs = ((KNodeEventLoop.current().hook.monotonicNanos() - startNanos) / 1_000_000L).coerceAtLeast(0L)
            log(LoggerLevel.TIMER, child, listOf("Function", name, "took ${elapsedMs}ms."))
        }
        return this
    }

    /**
     * Measures suspending execution of [block] under a child scope named [name].
     */
    suspend fun timerAsync(name: String, block: suspend (NullLogger) -> Unit): NullLogger {
        val child = extend(name)
        log(LoggerLevel.TIMER, child, listOf("Starting function", name))
        val startNanos = KNodeEventLoop.current().hook.monotonicNanos()
        try {
            block(child)
        } catch (err: Throwable) {
            log(LoggerLevel.ERROR, child, listOf("Function", name, "errored:", err))
            throw err
        } finally {
            val elapsedMs = ((KNodeEventLoop.current().hook.monotonicNanos() - startNanos) / 1_000_000L).coerceAtLeast(0L)
            log(LoggerLevel.TIMER, child, listOf("Function", name, "took ${elapsedMs}ms."))
        }
        return this
    }

    /**
     * Returns a new [NullLogger] with [extraScopes] appended to this logger's scopes.
     */
    fun extend(vararg extraScopes: String): NullLogger {
        val merged = lock.withLock {
            val out = ArrayList<String>(mutableScopes.size + extraScopes.size)
            out.addAll(mutableScopes)
            out.addAll(extraScopes)
            out
        }
        return NullLogger(*merged.toTypedArray())
    }

    /**
     * Executes [block] with a temporary child logger scoped with [name].
     */
    fun group(name: String, block: (NullLogger) -> Unit): NullLogger {
        block(extend(name))
        return this
    }

    /**
     * Replaces the scope at [index] (negative indices count from the end, default `-1`).
     */
    fun updateScopeName(scope: String, index: Int = -1): NullLogger {
        lock.withLock {
            val resolved = if (index < 0) mutableScopes.size + index else index
            mutableScopes[resolved] = scope
            cachedBackend = null
            cachedParsedScopes = null
        }
        return this
    }

    /**
     * Returns the raw scope string at [index] (negative indices count from the end, default `-1`),
     * or `null` if [index] is out of bounds.
     */
    fun scopeName(index: Int = -1): String? = lock.withLock {
        val resolved = if (index < 0) mutableScopes.size + index else index
        mutableScopes.getOrNull(resolved)
    }

    companion object {
        private val DECIMAL_REGEX = Regex("^\\d+$")

        /**
         * Exit callback invoked by [fatal]. Defaults to `KNodeProcess.exit` (or `process.exit` in standalone JS).
         */
        var exitHandler: (Int) -> Nothing
            get() = PlatformNullLoggerState.getExitHandler()
            set(value) {
                PlatformNullLoggerState.setExitHandler(value)
            }

        /**
         * Active [NullLoggerBackend], lazily resolved on first access unless explicitly assigned.
         */
        var active: NullLoggerBackend
            get() = PlatformNullLoggerState.getOrInitActiveBackend {
                NullLoggerBackendSelector.select(
                    requestedImpl = effectiveImpl(),
                    minLevel = minLevel(),
                    noColor = effectiveNoColor(),
                    format = currentFormat()
                )
            }
            set(value) {
                PlatformNullLoggerState.setActiveBackend(value)
            }

        /**
         * Configures NullLogger programmatically (primarily for browser or test setups).
         */
        fun configure(
            minLevel: LoggerLevel? = null,
            impl: String? = null,
            noColor: Boolean? = null,
            tagMode: NullLoggerFormat.TagMode? = null
        ) {
            PlatformNullLoggerState.configure(minLevel, impl, noColor, tagMode)
        }

        /**
         * Resets programmatic overrides and clears the cached [active] backend so env defaults apply again.
         */
        fun reset() {
            PlatformNullLoggerState.reset()
        }

        /**
         * Registers a [NullLoggerRelay] to receive structured [NullLoggerEntry] notifications,
         * returning a disposer that unregisters it.
         */
        fun addRelay(relay: NullLoggerRelay): () -> Unit {
            PlatformNullLoggerState.addRelay(relay)
            return { removeRelay(relay) }
        }

        /**
         * Unregisters [relay] from receiving [NullLoggerEntry] notifications.
         */
        fun removeRelay(relay: NullLoggerRelay) {
            PlatformNullLoggerState.removeRelay(relay)
        }

        /**
         * Removes all registered [NullLoggerRelay] observers.
         */
        fun clearRelays() {
            PlatformNullLoggerState.clearRelays()
        }

        internal fun currentFormat(): NullLoggerFormat {
            val mode = PlatformNullLoggerState.getConfiguredTagMode() ?: NullLoggerFormat.TagMode.fromEnv()
            return NullLoggerFormat(tagMode = mode)
        }

        private fun effectiveImpl(): String? =
            PlatformNullLoggerState.getConfiguredImpl()
                ?: PlatformNullLoggerState.getEnv("LOGGER_IMPL")?.takeIf { it.isNotEmpty() }

        private fun effectiveNoColor(): Boolean =
            PlatformNullLoggerState.getConfiguredNoColor()
                ?: !PlatformNullLoggerState.getEnv("NULLLOGGER_NO_COLOR").isNullOrEmpty()

        /**
         * Registers a named [NullLoggerBackend] factory selectable via `LOGGER_IMPL` or [configure].
         */
        fun registerBackend(id: String, factory: () -> NullLoggerBackend) {
            NullLoggerBackendSelector.registerBackend(id, factory)
        }

        /**
         * Returns the active backend's identifier.
         */
        fun impl(): String = active.id

        /**
         * Returns the active minimum logging level (`VERBOSE` env or `LoggerLevel.INFORMATION` by default).
         */
        fun minLevel(): LoggerLevel {
            val configured = PlatformNullLoggerState.getConfiguredMinLevel()
            if (configured != null) return configured
            val envVerbose = PlatformNullLoggerState.getEnv("VERBOSE")
            return if (envVerbose != null) parseMinLevelString(envVerbose) else LoggerLevel.INFORMATION
        }

        /**
         * Sets the minimum logging level to [level].
         */
        fun setMinLevel(level: LoggerLevel) {
            PlatformNullLoggerState.setConfiguredMinLevel(level)
        }

        /**
         * Sets the minimum logging level from an integer value (`0..7`, clamped).
         */
        fun setMinLevel(level: Int) {
            setMinLevel(LoggerLevel.fromValue(level.coerceIn(0, 7)) ?: LoggerLevel.INFORMATION)
        }

        /**
         * Sets the minimum logging level from an npm `VERBOSE` string (`"gears"`, `"debug"`, `"0"`..`"7"`, `"silent"`, etc.).
         */
        fun setMinLevel(level: String) {
            setMinLevel(parseMinLevelString(level))
        }

        private fun parseMinLevelString(raw: String): LoggerLevel {
            if (DECIMAL_REGEX.matches(raw)) {
                val n = raw.toIntOrNull() ?: 0
                val inverted = (7 - n).coerceIn(0, 7)
                return LoggerLevel.fromValue(inverted) ?: LoggerLevel.PERFORMANCE
            }
            return when (raw.lowercase()) {
                "gears" -> LoggerLevel.GEARS
                "debug", "debugging" -> LoggerLevel.DEBUGGING
                "timer", "timers" -> LoggerLevel.TIMER
                "info", "information" -> LoggerLevel.INFORMATION
                "warn", "warning" -> LoggerLevel.WARNING
                "err", "error" -> LoggerLevel.ERROR
                "fatal", "silent" -> LoggerLevel.FATAL
                else -> LoggerLevel.PERFORMANCE
            }
        }

        /**
         * Creates a [ColoredText] segment with a string color name, alias, or hex/numeric string.
         */
        fun makeColored(text: String, color: String): ColoredText = ColoredText(text, color)

        /**
         * Creates a [ColoredText] segment with an xterm-256 numeric color index.
         */
        fun makeColored(text: String, color: Int): ColoredText = ColoredText(text, color)

        /**
         * Logs [messages] at [level] with [loggerOrScopes] (`NullLogger`, `String`, `List<*>`, or `null`)
         * to [backend] (default [active]).
         */
        fun log(
            level: LoggerLevel,
            loggerOrScopes: Any? = null,
            messages: List<Any?>,
            backend: NullLoggerBackend = active
        ) {
            val globalMin = minLevel()
            val activeRelays = PlatformNullLoggerState.snapshotRelays()
            val shouldEmitBackend = level.value >= globalMin.value
            val matchingRelays = if (activeRelays.isEmpty()) {
                emptyList()
            } else {
                activeRelays.filter { level.value >= (it.minLevel ?: globalMin).value }
            }
            if (!shouldEmitBackend && matchingRelays.isEmpty()) return

            val parsedScopes: List<Any> = when (loggerOrScopes) {
                null -> emptyList()
                is NullLogger -> loggerOrScopes.resolveParsedScopes(backend)
                is String -> listOf(loggerOrScopes)
                is List<*> -> NullLoggerFormat.parseScopes(loggerOrScopes.filterNotNull().map { it.toString() })
                else -> listOf(loggerOrScopes.toString())
            }
            if (shouldEmitBackend) {
                backend.log(level, parsedScopes, messages)
            }
            if (matchingRelays.isNotEmpty() && PlatformNullLoggerRelayGuard.enter()) {
                try {
                    val rawScopes: List<String> = when (loggerOrScopes) {
                        null -> emptyList()
                        is NullLogger -> loggerOrScopes.scopes
                        is String -> listOf(loggerOrScopes)
                        is List<*> -> loggerOrScopes.filterNotNull().map { it.toString() }
                        else -> listOf(loggerOrScopes.toString())
                    }
                    val plainScopes = parsedScopes.map { NullLoggerFormat.plainScopeName(it) }
                    val format = currentFormat()
                    val entry = NullLoggerEntry(
                        timestampMs = KNodeEventLoop.current().hook.currentTimeMillis(),
                        level = level,
                        scopes = plainScopes,
                        rawScopes = rawScopes,
                        message = format.formatMessages(messages, colors = false),
                        renderedLine = format.formatLine(level, parsedScopes, messages, colors = false).trimEnd('\n')
                    )
                    for (relay in matchingRelays) {
                        relay.onLog(entry)
                    }
                } finally {
                    PlatformNullLoggerRelayGuard.exit()
                }
            }
        }

        fun gears(vararg messages: Any?) = log(LoggerLevel.GEARS, null, messages.toList())
        fun debugging(vararg messages: Any?) = log(LoggerLevel.DEBUGGING, null, messages.toList())
        fun debug(vararg messages: Any?) = log(LoggerLevel.DEBUGGING, null, messages.toList())
        fun performance(vararg messages: Any?) = log(LoggerLevel.PERFORMANCE, null, messages.toList())
        fun perf(vararg messages: Any?) = log(LoggerLevel.PERFORMANCE, null, messages.toList())
        fun information(vararg messages: Any?) = log(LoggerLevel.INFORMATION, null, messages.toList())
        fun info(vararg messages: Any?) = log(LoggerLevel.INFORMATION, null, messages.toList())
        fun warning(vararg messages: Any?) = log(LoggerLevel.WARNING, null, messages.toList())
        fun warn(vararg messages: Any?) = log(LoggerLevel.WARNING, null, messages.toList())
        fun error(vararg messages: Any?) = log(LoggerLevel.ERROR, null, messages.toList())

        fun fatal(vararg messages: Any?): Nothing {
            log(LoggerLevel.FATAL, null, messages.toList())
            exitHandler(1)
        }
    }
}
