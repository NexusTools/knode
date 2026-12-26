package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.ast.source.TextRange
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Ingests diagnostics from external compilers, typecheckers, and linters (`kotlinc`/Gradle,
 * `javac`, `tsc`, `mypy`, `rustc`/`cargo`, `gcc`/`clang`, `php`) and merges them cleanly
 * with internal [LintDiagnostic]s without duplicates.
 */
class ExternalDiagnosticBridge(
    private val workspace: AnalysisWorkspace
) {
    private val lock = KNodePlatformLock()
    private val externalByUri = LinkedHashMap<String, MutableList<LintDiagnostic>>()

    fun ingestToolOutput(toolName: String, rawOutput: String): List<LintDiagnostic> {
        val parsed = ArrayList<LintDiagnostic>()
        for (rawLine in rawOutput.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            parseLine(toolName, line)?.let { parsed.add(it) }
        }
        if (parsed.isNotEmpty()) {
            ingest(parsed)
        }
        return parsed
    }

    fun ingest(diagnostics: List<LintDiagnostic>) {
        lock.withLock {
            for (d in diagnostics) {
                val normUri = workspace.normalizeUri(d.uri)
                val normalized = d.copy(uri = normUri)
                val bucket = externalByUri.getOrPut(normUri) { ArrayList() }
                if (bucket.none { it.range == normalized.range && it.code == normalized.code && it.message == normalized.message }) {
                    bucket.add(normalized)
                }
            }
        }
    }

    fun clearForUri(uri: String) {
        val norm = workspace.normalizeUri(uri)
        lock.withLock {
            externalByUri.remove(norm)
        }
    }

    fun clearAll() {
        lock.withLock { externalByUri.clear() }
    }

    fun externalDiagnosticsFor(uri: String): List<LintDiagnostic> {
        val norm = workspace.normalizeUri(uri)
        return lock.withLock { externalByUri[norm]?.toList() ?: emptyList() }
    }

    fun mergeWithInternal(uri: String, internal: List<LintDiagnostic>): List<LintDiagnostic> {
        val ext = externalDiagnosticsFor(uri)
        if (ext.isEmpty()) return internal
        val merged = ArrayList<LintDiagnostic>(internal.size + ext.size)
        merged.addAll(internal)
        for (e in ext) {
            val isDuplicate = internal.any { i ->
                i.range.start == e.range.start && i.message.equals(e.message, ignoreCase = true)
            }
            if (!isDuplicate) {
                merged.add(e)
            }
        }
        return merged.sortedWith(compareBy<LintDiagnostic> { it.severity.ordinal }.thenBy { it.range.start })
    }

    private fun parseLine(toolName: String, line: String): LintDiagnostic? {
        // 1. Gradle / kotlinc / clang / rustc colon format: `e: file:///path/File.kt:12:5: message` or `path:12:5: error: message`
        val colonRegex = Regex("""^(?:[ew]:\s*)?(?:file://)?([A-Za-z]:[^:]+|[^:\s]+):(\d+):(?:(\d+):)?\s*(error|warning|info|note|hint)?[:\s]*(.+)$""", RegexOption.IGNORE_CASE)
        val colonMatch = colonRegex.find(line)
        if (colonMatch != null) {
            val path = workspace.normalizeUri(colonMatch.groupValues[1])
            val lineNum = colonMatch.groupValues[2].toIntOrNull()?.coerceAtLeast(1) ?: 1
            val colNum = colonMatch.groupValues[3].toIntOrNull()?.coerceAtLeast(1) ?: 1
            val sevStr = colonMatch.groupValues[4].lowercase()
            val msg = colonMatch.groupValues[5].trim()
            return buildDiagnostic(toolName, path, lineNum, colNum, sevStr, msg)
        }

        // 2. tsc paren format: `src/index.ts(10,5): error TS2345: message`
        val tscRegex = Regex("""^([^(]+)\((\d+),(\d+)\):\s*(error|warning|info)\s+([A-Z0-9]+):\s*(.+)$""", RegexOption.IGNORE_CASE)
        val tscMatch = tscRegex.find(line)
        if (tscMatch != null) {
            val path = workspace.normalizeUri(tscMatch.groupValues[1])
            val lineNum = tscMatch.groupValues[2].toIntOrNull()?.coerceAtLeast(1) ?: 1
            val colNum = tscMatch.groupValues[3].toIntOrNull()?.coerceAtLeast(1) ?: 1
            val sevStr = tscMatch.groupValues[4].lowercase()
            val code = tscMatch.groupValues[5]
            val msg = tscMatch.groupValues[6].trim()
            return buildDiagnostic(toolName, path, lineNum, colNum, sevStr, msg, code)
        }

        return null
    }

    private fun buildDiagnostic(
        toolName: String,
        uri: String,
        line: Int,
        col: Int,
        sevStr: String,
        message: String,
        code: String = LintCode.EXTERNAL
    ): LintDiagnostic {
        val severity = when (sevStr) {
            "warning" -> LintSeverity.WARNING
            "info", "note" -> LintSeverity.INFO
            "hint" -> LintSeverity.HINT
            else -> LintSeverity.ERROR
        }
        val doc = workspace.snapshot(uri)
        val range = if (doc != null) {
            val src = SourceDocument(uri, doc.text)
            val lineIdx = (line - 1).coerceIn(0, (src.lineCount - 1).coerceAtLeast(0))
            val lineRange = src.lineRange(lineIdx)
            val start = (lineRange.start + col - 1).coerceIn(0, src.length)
            val end = lineRange.end.coerceAtLeast(start)
            TextRange.of(start, end)
        } else {
            TextRange.EMPTY
        }
        return LintDiagnostic(
            uri = uri,
            range = range,
            severity = severity,
            code = code,
            message = message,
            source = toolName
        )
    }
}
