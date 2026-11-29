package com.nexustools.knode.jest.expect

/**
 * Custom assertion matcher contract registered with `expect.extend(...)`.
 */
fun interface CustomMatcher {
    fun match(actual: Any?, vararg expected: Any?): CustomMatcherResult
}
