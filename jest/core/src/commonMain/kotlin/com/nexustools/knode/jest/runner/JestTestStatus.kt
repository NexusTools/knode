package com.nexustools.knode.jest.runner

/**
 * Execution outcome status for a single Jest test case.
 */
enum class JestTestStatus {
    PASSED,
    FAILED,
    SKIPPED,
    TODO
}
