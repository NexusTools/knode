package com.nexustools.knode.jest.expect

/**
 * Result returned by a [CustomMatcher] registered via `expect.extend(...)`.
 */
data class CustomMatcherResult(
    val pass: Boolean,
    val message: () -> String
)
