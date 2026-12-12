package com.nexustools.knode.nulllogger

import com.nexustools.knode.io.KNodeWritable

/**
 * Plain-text [NullLoggerBackend] writing formatted entries to stdout/stderr (or injected writers).
 */
class TextLoggerBackend(
    private val outWriter: (String) -> Unit = { PlatformNullLoggerBackends.writeStdout(it) },
    private val errWriter: (String) -> Unit = { PlatformNullLoggerBackends.writeStderr(it) },
    private val format: NullLoggerFormat = NullLoggerFormat.default()
) : NullLoggerBackend {
    constructor(
        out: KNodeWritable,
        err: KNodeWritable = out,
        format: NullLoggerFormat = NullLoggerFormat.default()
    ) : this(
        outWriter = { out.write(it) },
        errWriter = { err.write(it) },
        format = format
    )

    override val id: String = ID

    override fun log(level: LoggerLevel, scopes: List<Any>, messages: List<Any?>) {
        if (level.value < NullLogger.minLevel().value) return
        val formatted = format.formatLine(
            level = level,
            scopes = scopes,
            messages = messages,
            colors = false
        )
        if (level.value >= LoggerLevel.ERROR.value) {
            errWriter(formatted)
        } else {
            outWriter(formatted)
        }
    }

    companion object {
        const val ID: String = "text"
    }
}
