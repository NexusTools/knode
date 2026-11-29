package com.nexustools.knode.jest.dsl

import com.nexustools.knode.jest.expect.ExpectFactory
import com.nexustools.knode.jest.mock.JestController

/**
 * Receiver scope inside `jestSuite(...)` and `describe(...)` providing suite, test, hook,
 * assertion, and mock/timer handles bound to the active [JestSuiteNode].
 */
class JestSuiteScope internal constructor(
    internal val node: JestSuiteNode,
    val jest: JestController = JestGlobalsState.controller
) {
    val expect: ExpectFactory = JestGlobalsState.expectFactory

    val describe: DescribeHandle = DescribeHandle(JestTestModifier.NORMAL) { node }
    val it: TestHandle = TestHandle(JestTestModifier.NORMAL) { node }
    val test: TestHandle = it

    fun xdescribe(name: String, block: JestSuiteScope.() -> Unit): JestSuiteNode =
        describe.skip(name, block)

    fun fdescribe(name: String, block: JestSuiteScope.() -> Unit): JestSuiteNode =
        describe.only(name, block)

    fun xit(
        name: String,
        timeoutMs: Long = 5000L,
        block: suspend JestTestContext.() -> Unit
    ) {
        it.skip(name, timeoutMs, block)
    }

    fun fit(
        name: String,
        timeoutMs: Long = 5000L,
        block: suspend JestTestContext.() -> Unit
    ) {
        it.only(name, timeoutMs, block)
    }

    fun xtest(
        name: String,
        timeoutMs: Long = 5000L,
        block: suspend JestTestContext.() -> Unit
    ) {
        test.skip(name, timeoutMs, block)
    }

    fun ftest(
        name: String,
        timeoutMs: Long = 5000L,
        block: suspend JestTestContext.() -> Unit
    ) {
        test.only(name, timeoutMs, block)
    }

    fun beforeAll(timeoutMs: Long = 5000L, block: suspend () -> Unit) {
        node.addHook(JestLifecycleHook(JestLifecyclePhase.BEFORE_ALL, timeoutMs, block))
    }

    fun afterAll(timeoutMs: Long = 5000L, block: suspend () -> Unit) {
        node.addHook(JestLifecycleHook(JestLifecyclePhase.AFTER_ALL, timeoutMs, block))
    }

    fun beforeEach(timeoutMs: Long = 5000L, block: suspend () -> Unit) {
        node.addHook(JestLifecycleHook(JestLifecyclePhase.BEFORE_EACH, timeoutMs, block))
    }

    fun afterEach(timeoutMs: Long = 5000L, block: suspend () -> Unit) {
        node.addHook(JestLifecycleHook(JestLifecyclePhase.AFTER_EACH, timeoutMs, block))
    }
}
