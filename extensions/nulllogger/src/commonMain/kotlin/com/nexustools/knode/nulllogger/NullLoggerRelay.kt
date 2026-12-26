package com.nexustools.knode.nulllogger

/**
 * Observer notified of structured [NullLoggerEntry] events regardless of the active output backend.
 */
interface NullLoggerRelay {
    val minLevel: LoggerLevel?
        get() = null

    fun onLog(entry: NullLoggerEntry)
}
