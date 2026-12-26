@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.nulllogger.js

import com.nexustools.knode.nulllogger.LoggerLevel
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic

/**
 * Severity levels for [JsNullLogger], ordered from lowest (`GEARS = 0`) to highest (`FATAL = 7`).
 */
@JsExport
@JsName("LoggerLevel")
enum class JsLoggerLevel(val value: Int) {
    GEARS(0),
    DEBUGGING(1),
    PERFORMANCE(2),
    TIMER(3),
    INFORMATION(4),
    WARNING(5),
    ERROR(6),
    FATAL(7);

    /**
     * Returns the fixed-width 5-character label used in formatted log tags.
     */
    fun levelLabel(): String = toCommon().levelLabel()

    internal fun toCommon(): LoggerLevel = when (this) {
        GEARS -> LoggerLevel.GEARS
        DEBUGGING -> LoggerLevel.DEBUGGING
        PERFORMANCE -> LoggerLevel.PERFORMANCE
        TIMER -> LoggerLevel.TIMER
        INFORMATION -> LoggerLevel.INFORMATION
        WARNING -> LoggerLevel.WARNING
        ERROR -> LoggerLevel.ERROR
        FATAL -> LoggerLevel.FATAL
    }

    companion object {
        /**
         * Highest logging level, used to suppress all output via [JsSilentLoggerBackend].
         */
        @JsStatic
        val SILENT: JsLoggerLevel = FATAL

        /**
         * Resolves a [JsLoggerLevel] from its integer [value], or returns `null` if unknown.
         */
        @JsStatic
        fun fromValue(value: Int): JsLoggerLevel? = entries.firstOrNull { it.value == value }
    }
}
