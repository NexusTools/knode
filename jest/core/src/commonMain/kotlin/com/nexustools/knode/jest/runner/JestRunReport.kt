package com.nexustools.knode.jest.runner

import com.nexustools.knode.jest.expect.AssertionFailureError

/**
 * Aggregated execution report summarizing test outcomes, suite counts, snapshot metrics,
 * and total elapsed run time.
 */
data class JestRunReport(
    val outcomes: List<JestTestOutcome>,
    val durationMs: Double,
    val startTimeMs: Long,
    val snapshotsAdded: Int = 0,
    val snapshotsUpdated: Int = 0,
    val snapshotsMatched: Int = 0,
    val snapshotsFailed: Int = 0,
    val bailedOut: Boolean = false
) {
    val totalCount: Int
        get() = outcomes.size

    val passedCount: Int
        get() = outcomes.count { it.status == JestTestStatus.PASSED }

    val failedCount: Int
        get() = outcomes.count { it.status == JestTestStatus.FAILED }

    val skippedCount: Int
        get() = outcomes.count { it.status == JestTestStatus.SKIPPED }

    val todoCount: Int
        get() = outcomes.count { it.status == JestTestStatus.TODO }

    val allPassed: Boolean
        get() = failedCount == 0

    val suiteCount: Int
        get() = outcomes.map { it.suiteName }.distinct().size

    val failedSuiteCount: Int
        get() = outcomes
            .groupBy { it.suiteName }
            .count { (_, list) -> list.any { it.status == JestTestStatus.FAILED } }

    val passedSuiteCount: Int
        get() = (suiteCount - failedSuiteCount).coerceAtLeast(0)

    fun formatSummary(): String = buildString {
        append("Test Suites: ")
        val suiteParts = mutableListOf<String>()
        if (failedSuiteCount > 0) suiteParts.add("$failedSuiteCount failed")
        if (passedSuiteCount > 0) suiteParts.add("$passedSuiteCount passed")
        suiteParts.add("$suiteCount total")
        append(suiteParts.joinToString(", ")).append('\n')

        append("Tests:       ")
        val testParts = mutableListOf<String>()
        if (failedCount > 0) testParts.add("$failedCount failed")
        if (skippedCount > 0) testParts.add("$skippedCount skipped")
        if (todoCount > 0) testParts.add("$todoCount todo")
        if (passedCount > 0) testParts.add("$passedCount passed")
        testParts.add("$totalCount total")
        append(testParts.joinToString(", ")).append('\n')

        val totalSnaps = snapshotsMatched + snapshotsAdded + snapshotsUpdated + snapshotsFailed
        if (totalSnaps > 0) {
            append("Snapshots:   ")
            val snapParts = mutableListOf<String>()
            if (snapshotsFailed > 0) snapParts.add("$snapshotsFailed failed")
            if (snapshotsAdded > 0) snapParts.add("$snapshotsAdded added")
            if (snapshotsUpdated > 0) snapParts.add("$snapshotsUpdated updated")
            if (snapshotsMatched > 0) snapParts.add("$snapshotsMatched passed")
            snapParts.add("$totalSnaps total")
            append(snapParts.joinToString(", ")).append('\n')
        }
        append("Time:        ").append(formatDuration(durationMs))
    }

    fun assertAllPassed() {
        if (allPassed) return
        val firstFailure = outcomes.firstOrNull { it.status == JestTestStatus.FAILED }
        val details = buildString {
            append(formatSummary())
            if (firstFailure != null) {
                append("\n\nFirst failure: ").append(firstFailure.fullName)
                if (!firstFailure.failureMessage.isNullOrBlank()) {
                    append('\n').append(firstFailure.failureMessage)
                }
            }
        }
        throw AssertionFailureError(
            message = details,
            matcherName = "assertAllPassed",
            expected = 0,
            actual = failedCount,
            cause = firstFailure?.error
        )
    }

    private fun formatDuration(ms: Double): String =
        if (ms >= 1000.0) {
            val secTenths = ((ms / 100.0).toLong()).toDouble() / 10.0
            "${secTenths}s"
        } else {
            "${ms.toLong()} ms"
        }
}
