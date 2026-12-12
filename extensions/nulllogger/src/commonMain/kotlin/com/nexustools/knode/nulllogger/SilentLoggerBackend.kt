package com.nexustools.knode.nulllogger

/**
 * No-op [NullLoggerBackend] used when `VERBOSE=silent` (or [LoggerLevel.SILENT]) is active.
 */
class SilentLoggerBackend : NullLoggerBackend {
    override val id: String = ID

    override fun log(level: LoggerLevel, scopes: List<Any>, messages: List<Any?>) {
        // Intentionally silent.
    }

    companion object {
        const val ID: String = "silent"
    }
}
