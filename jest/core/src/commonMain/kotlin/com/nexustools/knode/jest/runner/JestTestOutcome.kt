package com.nexustools.knode.jest.runner

/**
 * Detailed execution record for a single test case within a Jest run.
 */
data class JestTestOutcome(
    val suiteName: String,
    val testName: String,
    val fullName: String,
    val ancestors: List<String>,
    val status: JestTestStatus,
    val durationMs: Double,
    val retryCount: Int = 0,
    val error: Throwable? = null,
    val failureMessage: String? = null,
    val diff: String? = null,
    val expectedFailure: Boolean = false,
    val filePath: String? = null
)
