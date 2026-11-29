package com.nexustools.knode.jest.dsl

/**
 * Execution modifier applied to a [JestSuiteNode] or [JestTestCase].
 */
enum class JestTestModifier {
    NORMAL,
    ONLY,
    SKIP,
    TODO,
    FAILING,
    CONCURRENT
}
