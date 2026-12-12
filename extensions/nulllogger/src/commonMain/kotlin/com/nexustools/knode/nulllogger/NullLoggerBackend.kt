package com.nexustools.knode.nulllogger

/**
 * Output backend contract for [NullLogger].
 */
interface NullLoggerBackend {
    /**
     * Registered identifier of this backend (returned by [NullLogger.impl]).
     */
    val id: String

    /**
     * Whether this backend emits ANSI escape sequences when inspecting values.
     */
    val supportsColors: Boolean
        get() = false

    /**
     * Emits a log entry at [level] with parsed [scopes] (`String` or [ColoredText]) and [messages].
     */
    fun log(level: LoggerLevel, scopes: List<Any>, messages: List<Any?>)
}
