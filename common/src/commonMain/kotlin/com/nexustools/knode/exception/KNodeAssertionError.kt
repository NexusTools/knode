package com.nexustools.knode.exception

/**
 * Typed assertion failure matching Node.js `assert.AssertionError`.
 */
open class KNodeAssertionError(
    message: String? = null,
    val operator: String? = null,
    val actual: Any? = null,
    val expected: Any? = null,
    val generatedMessage: Boolean = message == null,
    cause: Throwable? = null
) : KNodeException(
    message = message ?: formatAssertionMessage(operator, actual, expected),
    cause = cause,
    code = "ERR_ASSERTION"
)

private fun formatAssertionMessage(
    operator: String?,
    actual: Any?,
    expected: Any?
): String = buildString {
    append("Expected values to satisfy assertion")
    if (operator != null) {
        append(" (")
        append(operator)
        append(')')
    }
    append(": actual=")
    append(actual)
    append(", expected=")
    append(expected)
}
