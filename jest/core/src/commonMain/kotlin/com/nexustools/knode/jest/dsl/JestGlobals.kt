package com.nexustools.knode.jest.dsl

import com.nexustools.knode.jest.expect.ExpectFactory
import com.nexustools.knode.jest.mock.JestController

/**
 * Declares and registers a root Jest test suite in [JestSuiteRegistry].
 */
fun jestSuite(
    name: String,
    filePath: String? = null,
    block: JestSuiteScope.() -> Unit
): JestSuiteNode {
    val root = JestSuiteNode(
        name = name,
        modifier = JestTestModifier.NORMAL,
        filePath = filePath,
        parent = null
    )
    JestSuiteRegistry.register(root)
    JestSuiteRegistry.withScope(root) {
        JestSuiteScope(root).block()
    }
    return root
}

val describe: DescribeHandle = DescribeHandle()

val it: TestHandle = TestHandle()

val test: TestHandle = it

val expect: ExpectFactory = JestGlobalsState.expectFactory

val jest: JestController
    get() = JestTestContext.currentOrNull()?.jest ?: JestGlobalsState.controller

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
    val node = JestSuiteRegistry.currentNodeOrNull()
        ?: error("beforeAll(...) must be called inside jestSuite(...) or describe(...)")
    node.addHook(JestLifecycleHook(JestLifecyclePhase.BEFORE_ALL, timeoutMs, block))
}

fun afterAll(timeoutMs: Long = 5000L, block: suspend () -> Unit) {
    val node = JestSuiteRegistry.currentNodeOrNull()
        ?: error("afterAll(...) must be called inside jestSuite(...) or describe(...)")
    node.addHook(JestLifecycleHook(JestLifecyclePhase.AFTER_ALL, timeoutMs, block))
}

fun beforeEach(timeoutMs: Long = 5000L, block: suspend () -> Unit) {
    val node = JestSuiteRegistry.currentNodeOrNull()
        ?: error("beforeEach(...) must be called inside jestSuite(...) or describe(...)")
    node.addHook(JestLifecycleHook(JestLifecyclePhase.BEFORE_EACH, timeoutMs, block))
}

fun afterEach(timeoutMs: Long = 5000L, block: suspend () -> Unit) {
    val node = JestSuiteRegistry.currentNodeOrNull()
        ?: error("afterEach(...) must be called inside jestSuite(...) or describe(...)")
    node.addHook(JestLifecycleHook(JestLifecyclePhase.AFTER_EACH, timeoutMs, block))
}
