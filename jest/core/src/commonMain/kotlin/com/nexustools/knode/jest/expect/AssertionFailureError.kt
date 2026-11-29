package com.nexustools.knode.jest.expect

import com.nexustools.knode.exception.KNodeAssertionError

/**
 * Structured Jest assertion failure carrying matcher diagnostics and expected/received diffs.
 */
class AssertionFailureError(
    message: String,
    val matcherName: String,
    expected: Any? = null,
    actual: Any? = null,
    val diff: String? = null,
    val isNot: Boolean = false,
    val callSite: String? = null,
    cause: Throwable? = null
) : KNodeAssertionError(
    message = message,
    operator = if (isNot) "not.$matcherName" else matcherName,
    actual = actual,
    expected = expected,
    generatedMessage = false,
    cause = cause
)
