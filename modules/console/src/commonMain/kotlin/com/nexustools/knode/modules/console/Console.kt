package com.nexustools.knode.modules.console

import com.nexustools.knode.api.KNodeConsoleModule
import com.nexustools.knode.api.KNodeTtyWriteStream
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeUtilInspectOptions
import com.nexustools.knode.modules.util.KNodeUtil
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.runtime.KNodeProcess
import kotlinx.coroutines.CancellationException

/**
 * Node.js-compatible `Console` class bound to [KNodeWritable] `stdout` / `stderr` streams.
 */
open class Console(
    private val stdoutProvider: () -> KNodeWritable,
    private val stderrProvider: () -> KNodeWritable = stdoutProvider,
    private val ignoreErrors: Boolean = false,
    private val colorMode: Boolean? = null,
    private val groupIndentation: Int = 2,
    private val baseInspectOptions: KNodeUtilInspectOptions = KNodeUtilInspectOptions()
) : KNodeConsoleModule {
    constructor(
        stdout: KNodeWritable,
        stderr: KNodeWritable = stdout,
        ignoreErrors: Boolean = false
    ) : this(
        stdoutProvider = { stdout },
        stderrProvider = { stderr },
        ignoreErrors = ignoreErrors
    )

    constructor(options: ConsoleOptions) : this(
        stdoutProvider = { options.stdout ?: KNodeProcess.stdout },
        stderrProvider = { options.stderr ?: options.stdout ?: KNodeProcess.stderr },
        ignoreErrors = options.ignoreErrors,
        colorMode = options.colorMode,
        groupIndentation = options.groupIndentation.coerceAtLeast(0),
        baseInspectOptions = options.inspectOptions
    )

    private val lock = KNodePlatformLock()
    private val timers = linkedMapOf<String, Long>()
    private val counters = linkedMapOf<String, Int>()
    private var groupDepth: Int = 0
    private var ignoredErrorCountValue: Int = 0
    private var lastIgnoredWriteError: Exception? = null

    internal fun ignoredErrorCount(): Int = lock.withLock { ignoredErrorCountValue }
    internal fun lastIgnoredError(): Exception? = lock.withLock { lastIgnoredWriteError }

    override fun log(vararg args: Any?) {
        writeFormatted(isErr = false, args = args)
    }

    override fun info(vararg args: Any?) {
        writeFormatted(isErr = false, args = args)
    }

    override fun debug(vararg args: Any?) {
        writeFormatted(isErr = false, args = args)
    }

    override fun warn(vararg args: Any?) {
        writeFormatted(isErr = true, args = args)
    }

    override fun error(vararg args: Any?) {
        writeFormatted(isErr = true, args = args)
    }

    override fun trace(vararg args: Any?) {
        val header = if (args.isEmpty()) {
            "Trace"
        } else {
            "Trace: ${formatForStream(isErr = true, args = args)}"
        }
        val stackLines = Throwable(header).stackTraceToString().lines()
        val filtered = buildString {
            append(header)
            for (line in stackLines.drop(1)) {
                if (line.contains("Console.trace") || line.contains("KNodeConsole.trace")) continue
                if (line.isNotBlank()) {
                    append('\n')
                    append(line)
                }
            }
        }
        writeIndentedLine(isErr = true, text = filtered)
    }

    override fun assert(condition: Boolean, vararg args: Any?) {
        if (condition) return
        val msg = if (args.isEmpty()) {
            "Assertion failed"
        } else {
            "Assertion failed: ${formatForStream(isErr = true, args = args)}"
        }
        writeIndentedLine(isErr = true, text = msg)
    }

    fun dir(obj: Any?, options: KNodeUtilInspectOptions = baseInspectOptions) {
        val rendered = KNodeUtil.inspect(obj, options)
        writeIndentedLine(isErr = false, text = rendered)
    }

    fun table(tabularData: Any?, properties: List<String>? = null) {
        if (tabularData == null) {
            log(tabularData)
            return
        }
        val rendered = renderTable(tabularData, properties)
        if (rendered == null) {
            log(tabularData)
        } else {
            writeIndentedLine(isErr = false, text = rendered)
        }
    }

    override fun time(label: String) {
        val now = KNodeEventLoop.current().hook.monotonicNanos()
        val alreadyExists = lock.withLock {
            if (timers.containsKey(label)) {
                true
            } else {
                timers[label] = now
                false
            }
        }
        if (alreadyExists) {
            warn("Warning: Label '$label' already exists for console.time()")
        }
    }

    override fun timeLog(label: String, vararg args: Any?) {
        val now = KNodeEventLoop.current().hook.monotonicNanos()
        val started = lock.withLock { timers[label] }
        if (started == null) {
            warn("Warning: No such label '$label' for console.timeLog()")
            return
        }
        val elapsedStr = formatDurationMs(now - started)
        val suffix = if (args.isEmpty()) "" else " ${formatForStream(isErr = false, args = args)}"
        writeIndentedLine(isErr = false, text = "$label: $elapsedStr$suffix")
    }

    override fun timeEnd(label: String) {
        val now = KNodeEventLoop.current().hook.monotonicNanos()
        val started = lock.withLock { timers.remove(label) }
        if (started == null) {
            warn("Warning: No such label '$label' for console.timeEnd()")
            return
        }
        val elapsedStr = formatDurationMs(now - started)
        writeIndentedLine(isErr = false, text = "$label: $elapsedStr")
    }

    override fun count(label: String) {
        val next = lock.withLock {
            val updated = (counters[label] ?: 0) + 1
            counters[label] = updated
            updated
        }
        writeIndentedLine(isErr = false, text = "$label: $next")
    }

    override fun countReset(label: String) {
        val existed = lock.withLock { counters.remove(label) != null }
        if (!existed) {
            warn("Warning: Count for '$label' does not exist")
        }
    }

    override fun group(vararg labels: Any?) {
        if (labels.isNotEmpty()) {
            log(*labels)
        }
        lock.withLock {
            groupDepth++
        }
    }

    override fun groupEnd() {
        lock.withLock {
            if (groupDepth > 0) groupDepth--
        }
    }

    override fun clear() {
        val stream = stdoutProvider()
        if ((stream as? KNodeTtyWriteStream)?.isTTY != false) {
            writeRaw(stream, "\u001B[2J\u001B[3J\u001B[H")
        }
    }

    override fun createConsole(stdout: KNodeWritable, stderr: KNodeWritable): KNodeConsoleModule =
        Console(stdout = stdout, stderr = stderr, ignoreErrors = ignoreErrors)

    private fun writeFormatted(isErr: Boolean, args: Array<out Any?>) {
        val text = formatForStream(isErr, args)
        writeIndentedLine(isErr, text)
    }

    private fun formatForStream(isErr: Boolean, args: Array<out Any?>): String {
        val stream = if (isErr) stderrProvider() else stdoutProvider()
        val useColor = colorMode ?: ((stream as? KNodeTtyWriteStream)?.hasColors() == true)
        val opts = baseInspectOptions.copy(colors = useColor)
        return KNodeUtil.formatArguments(opts, *args)
    }

    private fun writeIndentedLine(isErr: Boolean, text: String) {
        val indentSize = lock.withLock { groupDepth * groupIndentation }
        val formatted = if (indentSize <= 0) {
            "$text\n"
        } else {
            val prefix = " ".repeat(indentSize)
            text.lines().joinToString("\n") { "$prefix$it" } + "\n"
        }
        val stream = if (isErr) stderrProvider() else stdoutProvider()
        writeRaw(stream, formatted)
    }

    private fun writeRaw(stream: KNodeWritable, text: String) {
        val payload = KNodeBuffer.from(text)
        if (ignoreErrors) {
            if (stream.isWritable) {
                try {
                    stream.write(payload)
                } catch (err: Exception) {
                    if (err is CancellationException) throw err
                    lock.withLock {
                        ignoredErrorCountValue++
                        lastIgnoredWriteError = err
                    }
                }
            }
        } else {
            stream.write(payload)
        }
    }

    private fun formatDurationMs(nanos: Long): String {
        val safe = nanos.coerceAtLeast(0L)
        val msWhole = safe / 1_000_000L
        val microsFrac = (safe % 1_000_000L) / 1_000L
        val fracStr = microsFrac.toString().padStart(3, '0')
        return "$msWhole.${fracStr}ms"
    }

    private fun renderTable(tabularData: Any, properties: List<String>?): String? {
        val rows: List<Pair<String, Map<String, String>>> = when (tabularData) {
            is List<*> -> {
                if (tabularData.isEmpty()) return "(empty)"
                tabularData.mapIndexed { idx, item ->
                    idx.toString() to rowMapFor(item, properties)
                }
            }
            is Array<*> -> {
                if (tabularData.isEmpty()) return "(empty)"
                tabularData.mapIndexed { idx, item ->
                    idx.toString() to rowMapFor(item, properties)
                }
            }
            is Map<*, *> -> {
                if (tabularData.isEmpty()) return "(empty)"
                tabularData.entries.map { (k, v) ->
                    (k?.toString() ?: "null") to rowMapFor(v, properties)
                }
            }
            else -> return null
        }

        val columns = linkedSetOf<String>()
        for ((_, row) in rows) {
            columns.addAll(row.keys)
        }
        val filteredCols = if (properties != null) {
            properties.filter { it in columns }.ifEmpty { properties }
        } else {
            columns.toList()
        }

        val headers = listOf("(index)") + filteredCols
        val tableRows = rows.map { (idx, map) ->
            listOf(idx) + filteredCols.map { col -> map[col] ?: "" }
        }

        val widths = IntArray(headers.size) { c ->
            maxOf(headers[c].length, tableRows.maxOfOrNull { it[c].length } ?: 0)
        }

        fun border(left: Char, mid: Char, right: Char): String = buildString {
            append(left)
            for (c in widths.indices) {
                append("─".repeat(widths[c] + 2))
                append(if (c == widths.lastIndex) right else mid)
            }
        }

        fun rowLine(cells: List<String>): String = buildString {
            append('│')
            for (c in widths.indices) {
                append(' ')
                append(cells[c].padEnd(widths[c]))
                append(" │")
            }
        }

        return buildString {
            append(border('┌', '┬', '┐')).append('\n')
            append(rowLine(headers)).append('\n')
            append(border('├', '┼', '┤')).append('\n')
            for (r in tableRows) {
                append(rowLine(r)).append('\n')
            }
            append(border('└', '┴', '┘'))
        }
    }

    private fun rowMapFor(item: Any?, properties: List<String>?): Map<String, String> = when (item) {
        is Map<*, *> -> {
            val out = linkedMapOf<String, String>()
            for ((k, v) in item) {
                val key = k?.toString() ?: "null"
                if (properties == null || key in properties) {
                    out[key] = formatCell(v)
                }
            }
            out
        }
        is List<*> -> {
            val out = linkedMapOf<String, String>()
            item.forEachIndexed { idx, v ->
                val key = idx.toString()
                if (properties == null || key in properties) {
                    out[key] = formatCell(v)
                }
            }
            out
        }
        is Array<*> -> {
            val out = linkedMapOf<String, String>()
            item.forEachIndexed { idx, v ->
                val key = idx.toString()
                if (properties == null || key in properties) {
                    out[key] = formatCell(v)
                }
            }
            out
        }
        else -> mapOf("Values" to formatCell(item))
    }

    private fun formatCell(value: Any?): String = when (value) {
        null -> "null"
        is String -> "'$value'"
        else -> KNodeUtil.inspect(value, baseInspectOptions.copy(colors = false, compact = true))
    }
}
