package com.nexustools.knode.jest.reporter

import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.runner.JestPlatformRuntime
import com.nexustools.knode.jest.runner.JestRunConfig
import com.nexustools.knode.jest.runner.JestRunReport
import com.nexustools.knode.jest.runner.JestTestOutcome
import com.nexustools.knode.jest.runner.JestTestStatus
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Authentic Jest CLI reporter printing PASS/FAIL badges, nested test checkmarks,
 * assertion diffs, and final execution summaries.
 */
class JestConsoleReporter(
    private val config: JestRunConfig = JestRunConfig(),
    private val writer: (String) -> Unit = { JestPlatformRuntime.writeStdout(it) }
) : JestReporter {
    private val lock = KNodePlatformLock()

    override fun onSuiteComplete(suite: JestSuiteNode, outcomes: List<JestTestOutcome>) {
        if (outcomes.isEmpty()) return
        val anyFailed = outcomes.any { it.status == JestTestStatus.FAILED }
        val colors = config.colors
        val badge = if (anyFailed) {
            if (colors) "\u001B[41;37;1m FAIL \u001B[0m" else "FAIL"
        } else {
            if (colors) "\u001B[42;30;1m PASS \u001B[0m" else "PASS"
        }
        val title = suite.resolveFilePath()?.let { "${suite.name} ($it)" } ?: suite.name
        val out = buildString {
            append(badge).append(' ').append(title).append('\n')
            if (config.verbose || anyFailed) {
                for (outcome in outcomes) {
                    if (!config.verbose && outcome.status != JestTestStatus.FAILED) continue
                    val indent = "  ".repeat(outcome.ancestors.size.coerceAtLeast(1))
                    val symbol = when (outcome.status) {
                        JestTestStatus.PASSED -> if (colors) "\u001B[32m✓\u001B[0m" else "✓"
                        JestTestStatus.FAILED -> if (colors) "\u001B[31m✕\u001B[0m" else "✕"
                        JestTestStatus.SKIPPED -> if (colors) "\u001B[33m○ skipped\u001B[0m" else "○ skipped"
                        JestTestStatus.TODO -> if (colors) "\u001B[35m✎ todo\u001B[0m" else "✎ todo"
                    }
                    val label = if (outcome.ancestors.size > 1) {
                        (outcome.ancestors.drop(1) + outcome.testName).joinToString(" › ")
                    } else {
                        outcome.testName
                    }
                    append(indent).append(symbol).append(' ').append(label)
                    if (outcome.status == JestTestStatus.PASSED || outcome.status == JestTestStatus.FAILED) {
                        val ms = outcome.durationMs.toLong()
                        val timeText = " ($ms ms)"
                        append(if (colors) "\u001B[2m$timeText\u001B[0m" else timeText)
                    }
                    append('\n')
                }
            }
            if (anyFailed) {
                for (outcome in outcomes) {
                    if (outcome.status != JestTestStatus.FAILED) continue
                    append('\n')
                    val header = "  ● ${outcome.fullName}"
                    append(if (colors) "\u001B[31;1m$header\u001B[0m" else header).append("\n\n")
                    val msg = outcome.failureMessage ?: outcome.error?.message ?: "Test failed"
                    for (line in msg.replace("\r\n", "\n").split('\n')) {
                        append("    ").append(line).append('\n')
                    }
                    val trace = outcome.error?.stackTraceToString()
                    if (!trace.isNullOrBlank()) {
                        val traceLines = trace.replace("\r\n", "\n").split('\n')
                            .filter { it.isNotBlank() }
                            .take(6)
                        if (traceLines.size > 1) {
                            append('\n')
                            for (line in traceLines.drop(1)) {
                                append(if (colors) "\u001B[2m    $line\u001B[0m" else "    $line").append('\n')
                            }
                        }
                    }
                }
                append('\n')
            }
        }
        lock.withLock {
            writer(out)
        }
    }

    override fun onRunComplete(report: JestRunReport) {
        val summary = buildString {
            append('\n')
            append(report.formatSummary())
            append('\n')
        }
        lock.withLock {
            writer(summary)
        }
    }
}
