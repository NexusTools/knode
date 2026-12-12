package com.nexustools.knode.nulllogger

/**
 * Severity levels for [NullLogger], ordered from lowest (`GEARS = 0`) to highest (`FATAL = 7`).
 */
enum class LoggerLevel(val value: Int) {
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
    fun levelLabel(): String = when (this) {
        GEARS -> "Gears"
        DEBUGGING -> "Debug"
        PERFORMANCE -> "Perf "
        TIMER -> "Timer"
        INFORMATION -> "Info "
        WARNING -> "Warn "
        ERROR -> "Error"
        FATAL -> "Fatal"
    }

    companion object {
        /**
         * Highest logging level, used to suppress all output via [SilentLoggerBackend].
         */
        val SILENT: LoggerLevel = FATAL

        /**
         * Resolves a [LoggerLevel] from its integer [value], or returns `null` if unknown.
         */
        fun fromValue(value: Int): LoggerLevel? = entries.firstOrNull { it.value == value }
    }
}
