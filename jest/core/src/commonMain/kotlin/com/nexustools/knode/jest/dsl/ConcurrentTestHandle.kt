package com.nexustools.knode.jest.dsl

/**
 * Handle for concurrent tests (`it.concurrent`, `.only`, `.skip`, `.failing`, `.each`).
 */
class ConcurrentTestHandle internal constructor(
    private val modifier: JestTestModifier = JestTestModifier.NORMAL,
    private val nodeProvider: () -> JestSuiteNode = {
        JestSuiteRegistry.currentNodeOrNull()
            ?: error("it.concurrent(...) must be called inside jestSuite(...) or describe(...)")
    }
) {
    val only: ConcurrentTestHandle
        get() = ConcurrentTestHandle(JestTestModifier.ONLY, nodeProvider)

    val skip: ConcurrentTestHandle
        get() = ConcurrentTestHandle(JestTestModifier.SKIP, nodeProvider)

    val failing: ConcurrentTestHandle
        get() = ConcurrentTestHandle(JestTestModifier.FAILING, nodeProvider)

    operator fun invoke(
        name: String,
        timeoutMs: Long = 5000L,
        block: suspend JestTestContext.() -> Unit
    ) {
        val node = nodeProvider()
        val resolvedTimeout = if (timeoutMs == 5000L) node.resolveDefaultTimeoutMs(5000L) else timeoutMs
        node.addTest(
            JestTestCase(
                name = name,
                ancestors = node.ancestors(),
                timeoutMs = resolvedTimeout,
                retries = node.resolveRetryTimes(),
                modifier = modifier,
                concurrent = true,
                filePath = node.resolveFilePath(),
                block = block
            )
        )
    }

    fun <T> each(cases: Iterable<T>): JestEachBuilder<T> =
        JestEachBuilder(cases.toList(), modifier, concurrent = true, nodeProvider = nodeProvider)

    fun <T> each(vararg cases: T): JestEachBuilder<T> =
        JestEachBuilder(cases.toList(), modifier, concurrent = true, nodeProvider = nodeProvider)
}
