package com.nexustools.knode.jest.dsl

import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.jest.expect.AssertionFailureError
import com.nexustools.knode.jest.expect.ExpectFactory
import com.nexustools.knode.jest.mock.JestController
import com.nexustools.knode.jest.runner.JestPlatformRuntime
import com.nexustools.knode.jest.snapshot.SnapshotManager
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Per-test execution context passed into `it(...)` / `test(...)` blocks.
 */
class JestTestContext(
    val testName: String,
    val fullName: String,
    val ancestors: List<String>,
    val currentRetry: Int = 0,
    val signal: KNodeAbortSignal? = null,
    val filePath: String? = null,
    val jest: JestController = JestController(),
    internal val snapshotManager: SnapshotManager? = null
) {
    private val lock = KNodePlatformLock()
    private var expectedAssertionCount: Int? = null
    private var requireHasAssertions: Boolean = false
    private var recordedAssertions: Int = 0
    private val snapshotCounters = linkedMapOf<String, Int>()

    val expect: ExpectFactory = ExpectFactory(
        jestController = jest,
        snapshotManagerProvider = { snapshotManager },
        contextProvider = { this }
    )

    fun assertions(count: Int) {
        require(count >= 0) { "expect.assertions(count) requires a non-negative integer, got $count" }
        lock.withLock {
            expectedAssertionCount = count
        }
    }

    fun hasAssertions() {
        lock.withLock {
            requireHasAssertions = true
        }
    }

    internal fun recordAssertion() {
        lock.withLock {
            recordedAssertions++
        }
    }

    internal fun nextSnapshotIndex(key: String): Int = lock.withLock {
        val next = (snapshotCounters[key] ?: 0) + 1
        snapshotCounters[key] = next
        next
    }

    internal fun verifyAssertionExpectations() {
        val (expectedCount, needAny, actualCount) = lock.withLock {
            Triple(expectedAssertionCount, requireHasAssertions, recordedAssertions)
        }
        if (expectedCount != null && actualCount != expectedCount) {
            throw AssertionFailureError(
                message = "Expected $expectedCount assertions to be called, but received $actualCount in \"$fullName\"",
                matcherName = "assertions",
                expected = expectedCount,
                actual = actualCount
            )
        }
        if (needAny && actualCount == 0) {
            throw AssertionFailureError(
                message = "Expected at least one assertion to be called, but received none in \"$fullName\"",
                matcherName = "hasAssertions",
                expected = ">= 1",
                actual = 0
            )
        }
    }

    companion object {
        internal fun currentOrNull(): JestTestContext? =
            JestPlatformRuntime.getActiveTestContext() as? JestTestContext

        internal inline fun <T> withActive(context: JestTestContext, block: () -> T): T {
            val previous = JestPlatformRuntime.getActiveTestContext()
            JestPlatformRuntime.setActiveTestContext(context)
            try {
                return block()
            } finally {
                JestPlatformRuntime.setActiveTestContext(previous)
            }
        }
    }
}
