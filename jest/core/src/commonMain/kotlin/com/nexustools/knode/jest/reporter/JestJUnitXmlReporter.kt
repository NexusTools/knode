package com.nexustools.knode.jest.reporter

import com.nexustools.knode.jest.expect.AssertionFailureError
import com.nexustools.knode.jest.runner.JestPlatformRuntime
import com.nexustools.knode.jest.runner.JestRunReport
import com.nexustools.knode.jest.runner.JestTestOutcome
import com.nexustools.knode.jest.runner.JestTestStatus
import com.nexustools.knode.jest.snapshot.PlatformSnapshotStorage
import kotlin.math.roundToLong

/**
 * Generates CI/Gradle-standard JUnit XML reports (`<testsuites>`, `<testsuite>`, `<testcase>`)
 * with XML 1.0 control-character sanitization and strict attribute/element escaping.
 */
class JestJUnitXmlReporter(
    private val outputFile: String? = null,
    private val perSuiteOutputDir: String? = null,
    private val suiteNameOverride: String? = null,
    private val writer: (String) -> Unit = { JestPlatformRuntime.writeStdout(it) }
) : JestReporter {
    var lastXml: String = ""
        private set

    override fun onRunComplete(report: JestRunReport) {
        val combinedXml = formatRunReport(report, suiteNameOverride)
        lastXml = combinedXml

        val outPath = outputFile?.takeIf { it.isNotBlank() }
        val suiteDir = perSuiteOutputDir?.takeIf { it.isNotBlank() }

        if (outPath != null) {
            PlatformSnapshotStorage.writeText(outPath, combinedXml)
        }
        if (suiteDir != null) {
            writePerSuiteFiles(suiteDir, report, suiteNameOverride)
        }
        if (outPath == null && suiteDir == null) {
            writer(combinedXml + "\n")
        }
    }

    /**
     * Renders [report] as a complete `<testsuites>` JUnit XML document, optionally overriding
     * the top-level / single-suite name via [suiteNameOverride].
     */
    fun formatRunReport(report: JestRunReport, suiteNameOverride: String? = null): String {
        val bySuite = report.outcomes.groupBy { it.suiteName }
        val totalTests = report.totalCount
        val totalFailures = report.failedCount
        val totalSkipped = report.skippedCount + report.todoCount
        val totalTime = formatSeconds(report.durationMs)
        val timestamp = formatIsoTimestamp(report.startTimeMs)
        val trimmedOverride = suiteNameOverride?.trim()?.takeIf { it.isNotEmpty() }

        return buildString {
            appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
            append("<testsuites")
            if (trimmedOverride != null) {
                append(" name=\"").append(escapeXml(trimmedOverride)).append('"')
            }
            append(" tests=\"").append(totalTests).append('"')
            append(" failures=\"").append(totalFailures).append('"')
            append(" errors=\"0\"")
            append(" skipped=\"").append(totalSkipped).append('"')
            append(" time=\"").append(totalTime).append('"')
            if (bySuite.isEmpty() && trimmedOverride == null) {
                appendLine("/>")
                return@buildString
            }
            appendLine(">")
            if (bySuite.isEmpty() && trimmedOverride != null) {
                append("  ")
                appendSuiteElement(
                    out = this,
                    suiteName = trimmedOverride,
                    outcomes = emptyList(),
                    durationMs = report.durationMs,
                    timestamp = timestamp,
                    indent = "  "
                )
            } else {
                val singleSuiteOverride = if (bySuite.size == 1) trimmedOverride else null
                for ((rawSuiteName, suiteOutcomes) in bySuite) {
                    val effectiveName = singleSuiteOverride ?: rawSuiteName
                    val suiteDurationMs = suiteOutcomes.sumOf { it.durationMs }
                    appendSuiteElement(
                        out = this,
                        suiteName = effectiveName,
                        outcomes = suiteOutcomes,
                        durationMs = suiteDurationMs,
                        timestamp = timestamp,
                        indent = "  "
                    )
                }
            }
            append("</testsuites>")
        }
    }

    /**
     * Renders a standalone `<testsuite>` JUnit XML document for a single suite's [outcomes].
     */
    fun formatSuiteReport(
        suiteName: String,
        outcomes: List<JestTestOutcome>,
        startTimeMs: Long
    ): String {
        val durationMs = outcomes.sumOf { it.durationMs }
        val timestamp = formatIsoTimestamp(startTimeMs)
        return buildString {
            appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
            appendSuiteElement(
                out = this,
                suiteName = suiteName,
                outcomes = outcomes,
                durationMs = durationMs,
                timestamp = timestamp,
                indent = ""
            )
        }.trimEnd('\n')
    }

    private fun writePerSuiteFiles(
        dirPath: String,
        report: JestRunReport,
        suiteNameOverride: String?
    ) {
        val cleanDir = dirPath.trimEnd('/', '\\')
        val bySuite = report.outcomes.groupBy { it.suiteName }
        val trimmedOverride = suiteNameOverride?.trim()?.takeIf { it.isNotEmpty() }
        val usedFileNames = mutableSetOf<String>()

        if (bySuite.isEmpty()) {
            if (trimmedOverride != null) {
                val fileName = "TEST-${sanitizeFileName(trimmedOverride)}.xml"
                val content = formatSuiteReport(trimmedOverride, emptyList(), report.startTimeMs)
                PlatformSnapshotStorage.writeText("$cleanDir/$fileName", content)
            }
            return
        }

        val singleSuiteOverride = if (bySuite.size == 1) trimmedOverride else null
        for ((rawSuiteName, suiteOutcomes) in bySuite) {
            val effectiveName = singleSuiteOverride ?: rawSuiteName
            val baseSanitized = sanitizeFileName(effectiveName)
            var candidate = "TEST-$baseSanitized.xml"
            var counter = 2
            while (!usedFileNames.add(candidate)) {
                candidate = "TEST-$baseSanitized-$counter.xml"
                counter++
            }
            val content = formatSuiteReport(effectiveName, suiteOutcomes, report.startTimeMs)
            PlatformSnapshotStorage.writeText("$cleanDir/$candidate", content)
        }
    }

    private fun appendSuiteElement(
        out: StringBuilder,
        suiteName: String,
        outcomes: List<JestTestOutcome>,
        durationMs: Double,
        timestamp: String,
        indent: String
    ) {
        val failures = outcomes.count { it.status == JestTestStatus.FAILED }
        val skipped = outcomes.count { it.status == JestTestStatus.SKIPPED || it.status == JestTestStatus.TODO }
        val childIndent = "$indent  "
        val grandChildIndent = "$childIndent  "

        out.append(indent)
        out.append("<testsuite name=\"").append(escapeXml(suiteName)).append('"')
        out.append(" tests=\"").append(outcomes.size).append('"')
        out.append(" failures=\"").append(failures).append('"')
        out.append(" errors=\"0\"")
        out.append(" skipped=\"").append(skipped).append('"')
        out.append(" time=\"").append(formatSeconds(durationMs)).append('"')
        out.append(" timestamp=\"").append(escapeXml(timestamp)).append('"')
        out.appendLine(">")

        for (outcome in outcomes) {
            val className = if (outcome.ancestors.isNotEmpty()) {
                outcome.ancestors.joinToString(".")
            } else {
                suiteName
            }
            val caseTime = formatSeconds(outcome.durationMs)
            out.append(childIndent)
            out.append("<testcase classname=\"").append(escapeXml(className)).append('"')
            out.append(" name=\"").append(escapeXml(outcome.testName)).append('"')
            out.append(" time=\"").append(caseTime).append('"')

            when (outcome.status) {
                JestTestStatus.PASSED -> {
                    val noteParts = mutableListOf<String>()
                    if (outcome.expectedFailure) noteParts.add("expectedFailure=true")
                    if (outcome.retryCount > 0) noteParts.add("retries=${outcome.retryCount}")
                    if (noteParts.isEmpty()) {
                        out.appendLine("/>")
                    } else {
                        out.appendLine(">")
                        out.append(grandChildIndent)
                        out.append("<system-out>").append(escapeXml(noteParts.joinToString(", "))).appendLine("</system-out>")
                        out.append(childIndent).appendLine("</testcase>")
                    }
                }
                JestTestStatus.FAILED -> {
                    out.appendLine(">")
                    val msg = outcome.failureMessage ?: outcome.error?.message ?: "Test failed"
                    val errType = outcome.error?.let { it::class.simpleName } ?: "AssertionError"
                    val detail = buildFailureDetail(outcome, msg)
                    out.append(grandChildIndent)
                    out.append("<failure message=\"").append(escapeXml(msg)).append('"')
                    out.append(" type=\"").append(escapeXml(errType)).append('"')
                    out.append(">")
                    out.append(escapeXml(detail))
                    out.appendLine("</failure>")
                    out.append(childIndent).appendLine("</testcase>")
                }
                JestTestStatus.SKIPPED -> {
                    out.appendLine(">")
                    out.append(grandChildIndent).appendLine("<skipped/>")
                    out.append(childIndent).appendLine("</testcase>")
                }
                JestTestStatus.TODO -> {
                    out.appendLine(">")
                    out.append(grandChildIndent).appendLine("""<skipped message="todo"/>""")
                    out.append(childIndent).appendLine("</testcase>")
                }
            }
        }

        val passed = outcomes.count { it.status == JestTestStatus.PASSED }
        val systemOutSummary = "Suite $suiteName: ${outcomes.size} total, $passed passed, $failures failed, $skipped skipped"
        out.append(childIndent)
        out.append("<system-out>").append(escapeXml(systemOutSummary)).appendLine("</system-out>")
        out.append(indent).appendLine("</testsuite>")
    }

    private fun buildFailureDetail(outcome: JestTestOutcome, message: String): String = buildString {
        val stack = outcome.error?.stackTraceToString()
        if (!stack.isNullOrBlank()) {
            append(stack.trimEnd())
        } else {
            append(message)
        }
        val diff = outcome.diff ?: (outcome.error as? AssertionFailureError)?.diff
        if (!diff.isNullOrBlank() && !contains(diff)) {
            append('\n').append(diff.trimEnd())
        }
    }

    private fun sanitizeFileName(raw: String): String {
        val cleaned = buildString(raw.length) {
            for (ch in raw) {
                when {
                    ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '.' || ch == '_' || ch == '-' -> append(ch)
                    else -> append('_')
                }
            }
        }.trim('_', '.')
        return cleaned.ifEmpty { "suite" }
    }

    private fun formatSeconds(durationMs: Double): String {
        val clampedMs = durationMs.coerceAtLeast(0.0)
        val wholeMs = if (clampedMs.isFinite()) clampedMs.roundToLong() else 0L
        val secs = wholeMs / 1000L
        val millis = wholeMs % 1000L
        return "$secs.${millis.toString().padStart(3, '0')}"
    }

    private fun formatIsoTimestamp(epochMs: Long): String {
        val totalSeconds = floorDiv(epochMs, 1000L)
        val days = floorDiv(totalSeconds, 86400L)
        val secOfDay = floorMod(totalSeconds, 86400L)
        val hour = (secOfDay / 3600L).toInt()
        val minute = ((secOfDay % 3600L) / 60L).toInt()
        val second = (secOfDay % 60L).toInt()

        // Howard Hinnant civil-from-days algorithm (UTC proleptic Gregorian calendar).
        val z = days + 719468L
        val era = (if (z >= 0L) z else z - 146096L) / 146097L
        val doe = z - era * 146097L
        val yoe = (doe - doe / 1460L + doe / 36524L - doe / 146096L) / 365L
        val y = yoe + era * 400L
        val doy = doe - (365L * yoe + yoe / 4L - yoe / 100L)
        val mp = (5L * doy + 2L) / 153L
        val day = (doy - (153L * mp + 2L) / 5L + 1L).toInt()
        val month = (mp + (if (mp < 10L) 3L else -9L)).toInt()
        val year = (y + (if (month <= 2) 1L else 0L)).toInt()

        return buildString(20) {
            append(year.toString().padStart(4, '0')).append('-')
            append(month.toString().padStart(2, '0')).append('-')
            append(day.toString().padStart(2, '0')).append('T')
            append(hour.toString().padStart(2, '0')).append(':')
            append(minute.toString().padStart(2, '0')).append(':')
            append(second.toString().padStart(2, '0')).append('Z')
        }
    }

    private fun floorDiv(a: Long, b: Long): Long {
        var r = a / b
        if ((a xor b) < 0L && r * b != a) r--
        return r
    }

    private fun floorMod(a: Long, b: Long): Long = a - floorDiv(a, b) * b

    companion object {
        /**
         * Formats [report] as a combined `<testsuites>` JUnit XML string.
         */
        fun formatRunReport(report: JestRunReport, suiteNameOverride: String? = null): String =
            JestJUnitXmlReporter().formatRunReport(report, suiteNameOverride)

        /**
         * Strips characters prohibited by XML 1.0 (`#x9 | #xA | #xD | [#x20-#xD7FF] | [#xE000-#xFFFD] | [#x10000-#x10FFFF]`).
         */
        fun stripIllegalXmlChars(text: String): String = buildString(text.length) {
            var i = 0
            while (i < text.length) {
                val ch = text[i]
                when {
                    ch.isHighSurrogate() -> {
                        if (i + 1 < text.length && text[i + 1].isLowSurrogate()) {
                            append(ch)
                            append(text[i + 1])
                            i += 2
                        } else {
                            i++
                        }
                    }
                    ch.isLowSurrogate() -> {
                        i++
                    }
                    isLegalXml10Char(ch) -> {
                        append(ch)
                        i++
                    }
                    else -> {
                        i++
                    }
                }
            }
        }

        /**
         * Strips illegal XML 1.0 characters and escapes `&`, `<`, `>`, `"`, and `'`.
         */
        fun escapeXml(text: String): String = buildString(text.length) {
            var i = 0
            while (i < text.length) {
                val ch = text[i]
                when {
                    ch.isHighSurrogate() -> {
                        if (i + 1 < text.length && text[i + 1].isLowSurrogate()) {
                            append(ch)
                            append(text[i + 1])
                            i += 2
                        } else {
                            i++
                        }
                    }
                    ch.isLowSurrogate() -> {
                        i++
                    }
                    !isLegalXml10Char(ch) -> {
                        i++
                    }
                    ch == '&' -> {
                        append("&amp;")
                        i++
                    }
                    ch == '<' -> {
                        append("&lt;")
                        i++
                    }
                    ch == '>' -> {
                        append("&gt;")
                        i++
                    }
                    ch == '"' -> {
                        append("&quot;")
                        i++
                    }
                    ch == '\'' -> {
                        append("&apos;")
                        i++
                    }
                    else -> {
                        append(ch)
                        i++
                    }
                }
            }
        }

        private fun isLegalXml10Char(ch: Char): Boolean {
            val code = ch.code
            return code == 0x9 ||
                code == 0xA ||
                code == 0xD ||
                (code in 0x20..0xD7FF) ||
                (code in 0xE000..0xFFFD)
        }
    }
}
