package com.nexustools.knode.conformance.nodejs

/**
 * Result of matching stdout/stderr output from a `message/` or `pseudo-tty/` test
 * against its paired `.out` golden file.
 */
data class MessageTestResult(
    val matched: Boolean,
    val expectedLineCount: Int,
    val actualLineCount: Int,
    val mismatchDetail: String? = null
)
