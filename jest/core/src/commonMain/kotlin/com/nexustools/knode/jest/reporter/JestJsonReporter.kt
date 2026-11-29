package com.nexustools.knode.jest.reporter

import com.nexustools.knode.jest.runner.JestPlatformRuntime
import com.nexustools.knode.jest.runner.JestRunReport
import com.nexustools.knode.jest.runner.JestTestOutcome
import com.nexustools.knode.jest.runner.JestTestStatus
import com.nexustools.knode.jest.snapshot.PlatformSnapshotStorage

/**
 * Produces Jest-compatible JSON reports (`--json`, optionally written via `--outputFile`).
 */
class JestJsonReporter(
    private val outputFile: String? = null,
    private val writer: (String) -> Unit = { JestPlatformRuntime.writeStdout(it) }
) : JestReporter {
    var lastJson: String = ""
        private set

    override fun onRunComplete(report: JestRunReport) {
        val json = renderJson(report)
        lastJson = json
        if (!outputFile.isNullOrBlank()) {
            PlatformSnapshotStorage.writeText(outputFile, json)
        } else {
            writer(json + "\n")
        }
    }

    fun renderJson(report: JestRunReport): String {
        val bySuite = report.outcomes.groupBy { it.suiteName }
        return buildString {
            append("{\n")
            append("  \"numTotalTestSuites\": ").append(report.suiteCount).append(",\n")
            append("  \"numPassedTestSuites\": ").append(report.passedSuiteCount).append(",\n")
            append("  \"numFailedTestSuites\": ").append(report.failedSuiteCount).append(",\n")
            append("  \"numTotalTests\": ").append(report.totalCount).append(",\n")
            append("  \"numPassedTests\": ").append(report.passedCount).append(",\n")
            append("  \"numFailedTests\": ").append(report.failedCount).append(",\n")
            append("  \"numPendingTests\": ").append(report.skippedCount).append(",\n")
            append("  \"numTodoTests\": ").append(report.todoCount).append(",\n")
            append("  \"success\": ").append(report.allPassed).append(",\n")
            append("  \"startTime\": ").append(report.startTimeMs).append(",\n")
            append("  \"durationMs\": ").append(report.durationMs).append(",\n")
            append("  \"snapshot\": {\n")
            append("    \"added\": ").append(report.snapshotsAdded).append(",\n")
            append("    \"updated\": ").append(report.snapshotsUpdated).append(",\n")
            append("    \"matched\": ").append(report.snapshotsMatched).append(",\n")
            append("    \"unmatched\": ").append(report.snapshotsFailed).append("\n")
            append("  },\n")
            append("  \"testResults\": [\n")
            val suiteEntries = bySuite.entries.toList()
            for (sIdx in suiteEntries.indices) {
                val (suiteName, outcomes) = suiteEntries[sIdx]
                val suiteStatus = if (outcomes.any { it.status == JestTestStatus.FAILED }) "failed" else "passed"
                val filePath = outcomes.firstNotNullOfOrNull { it.filePath } ?: suiteName
                append("    {\n")
                append("      \"name\": ").append(jsonString(filePath)).append(",\n")
                append("      \"suiteName\": ").append(jsonString(suiteName)).append(",\n")
                append("      \"status\": ").append(jsonString(suiteStatus)).append(",\n")
                append("      \"assertionResults\": [\n")
                for (oIdx in outcomes.indices) {
                    val o = outcomes[oIdx]
                    append(renderAssertionJson(o))
                    if (oIdx < outcomes.size - 1) append(',')
                    append('\n')
                }
                append("      ]\n")
                append("    }")
                if (sIdx < suiteEntries.size - 1) append(',')
                append('\n')
            }
            append("  ]\n")
            append("}")
        }
    }

    private fun renderAssertionJson(outcome: JestTestOutcome): String {
        val statusStr = when (outcome.status) {
            JestTestStatus.PASSED -> "passed"
            JestTestStatus.FAILED -> "failed"
            JestTestStatus.SKIPPED -> "pending"
            JestTestStatus.TODO -> "todo"
        }
        return buildString {
            append("        {\n")
            append("          \"title\": ").append(jsonString(outcome.testName)).append(",\n")
            append("          \"fullName\": ").append(jsonString(outcome.fullName)).append(",\n")
            append("          \"ancestorTitles\": [")
            append(outcome.ancestors.joinToString(", ") { jsonString(it) })
            append("],\n")
            append("          \"status\": ").append(jsonString(statusStr)).append(",\n")
            append("          \"duration\": ").append(outcome.durationMs).append(",\n")
            append("          \"retryReasons\": [],\n")
            append("          \"failureMessages\": [")
            val msg = outcome.failureMessage ?: outcome.error?.message
            if (outcome.status == JestTestStatus.FAILED && msg != null) {
                append(jsonString(msg))
            }
            append("]\n")
            append("        }")
        }
    }

    private fun jsonString(value: String): String = buildString(value.length + 2) {
        append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                else -> {
                    if (ch.code < 0x20) {
                        val hex = ch.code.toString(16).padStart(4, '0')
                        append("\\u").append(hex)
                    } else {
                        append(ch)
                    }
                }
            }
        }
        append('"')
    }
}
