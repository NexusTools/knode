package com.nexustools.knode.jest.reporter

import com.nexustools.knode.exception.KNodeAssertionError
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.JestTestCase
import com.nexustools.knode.jest.runner.JestPlatformRuntime
import com.nexustools.knode.jest.runner.JestRunReport
import com.nexustools.knode.jest.runner.JestTestOutcome
import com.nexustools.knode.jest.runner.JestTestStatus
import com.nexustools.knode.jest.snapshot.PrettyFormat
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Emits IntelliJ IDEA / Android Studio TeamCity service messages (`##teamcity[...]`)
 * so native IDE test runners render hierarchical pass/fail trees without JUnit.
 */
class JestTeamCityReporter(
    private val writer: (String) -> Unit = { JestPlatformRuntime.writeStdout(it) }
) : JestReporter {
    private val lock = KNodePlatformLock()
    private val openSuiteStack = mutableListOf<String>()

    override fun onTestStart(test: JestTestCase) {
        lock.withLock {
            syncSuiteStackLocked(test.ancestors)
            writer("##teamcity[testStarted name='${escape(test.name)}' captureStandardOutput='true']\n")
        }
    }

    override fun onTestComplete(outcome: JestTestOutcome) {
        lock.withLock {
            syncSuiteStackLocked(outcome.ancestors)
            val nameEsc = escape(outcome.testName)
            when (outcome.status) {
                JestTestStatus.PASSED -> {
                    writer("##teamcity[testFinished name='$nameEsc' duration='${outcome.durationMs.toLong()}']\n")
                }
                JestTestStatus.FAILED -> {
                    val msg = escape(outcome.failureMessage ?: outcome.error?.message ?: "Test failed")
                    val details = escape(outcome.error?.stackTraceToString() ?: "")
                    val assertionErr = outcome.error as? KNodeAssertionError
                    if (assertionErr != null && (assertionErr.expected != null || assertionErr.actual != null)) {
                        val exp = escape(PrettyFormat.format(assertionErr.expected))
                        val act = escape(PrettyFormat.format(assertionErr.actual))
                        writer(
                            "##teamcity[testFailed name='$nameEsc' message='$msg' details='$details' " +
                                "type='comparisonFailure' actual='$act' expected='$exp']\n"
                        )
                    } else {
                        writer("##teamcity[testFailed name='$nameEsc' message='$msg' details='$details']\n")
                    }
                    writer("##teamcity[testFinished name='$nameEsc' duration='${outcome.durationMs.toLong()}']\n")
                }
                JestTestStatus.SKIPPED -> {
                    writer("##teamcity[testIgnored name='$nameEsc' message='skipped']\n")
                }
                JestTestStatus.TODO -> {
                    writer("##teamcity[testIgnored name='$nameEsc' message='todo']\n")
                }
            }
        }
    }

    override fun onSuiteComplete(suite: JestSuiteNode, outcomes: List<JestTestOutcome>) {
        lock.withLock {
            closeAllSuitesLocked()
        }
    }

    override fun onRunComplete(report: JestRunReport) {
        lock.withLock {
            closeAllSuitesLocked()
        }
    }

    private fun syncSuiteStackLocked(targetAncestors: List<String>) {
        var commonPrefix = 0
        while (commonPrefix < openSuiteStack.size &&
            commonPrefix < targetAncestors.size &&
            openSuiteStack[commonPrefix] == targetAncestors[commonPrefix]
        ) {
            commonPrefix++
        }
        while (openSuiteStack.size > commonPrefix) {
            val closing = openSuiteStack.removeAt(openSuiteStack.size - 1)
            writer("##teamcity[testSuiteFinished name='${escape(closing)}']\n")
        }
        for (idx in commonPrefix until targetAncestors.size) {
            val opening = targetAncestors[idx]
            openSuiteStack.add(opening)
            writer("##teamcity[testSuiteStarted name='${escape(opening)}']\n")
        }
    }

    private fun closeAllSuitesLocked() {
        while (openSuiteStack.isNotEmpty()) {
            val closing = openSuiteStack.removeAt(openSuiteStack.size - 1)
            writer("##teamcity[testSuiteFinished name='${escape(closing)}']\n")
        }
    }

    private fun escape(text: String): String = buildString(text.length + 8) {
        for (ch in text) {
            when (ch) {
                '|' -> append("||")
                '\'' -> append("|'")
                '\n' -> append("|n")
                '\r' -> append("|r")
                '[' -> append("|[")
                ']' -> append("|]")
                else -> append(ch)
            }
        }
    }
}
