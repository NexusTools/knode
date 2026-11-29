package com.nexustools.knode.jest.dsl

/**
 * Handle implementing `it` / `test`, `.only`, `.skip`, `.todo`, `.failing`, `.concurrent`, and `.each`.
 */
class TestHandle internal constructor(
    private val modifier: JestTestModifier = JestTestModifier.NORMAL,
    private val nodeProvider: () -> JestSuiteNode = {
        JestSuiteRegistry.currentNodeOrNull()
            ?: error("it(...)/test(...) must be called inside jestSuite(...) or describe(...)")
    }
) {
    val only: TestHandle
        get() = TestHandle(JestTestModifier.ONLY, nodeProvider)

    val skip: TestHandle
        get() = TestHandle(JestTestModifier.SKIP, nodeProvider)

    val failing: TestHandle
        get() = TestHandle(JestTestModifier.FAILING, nodeProvider)

    val concurrent: ConcurrentTestHandle
        get() = ConcurrentTestHandle(modifier, nodeProvider)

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
                concurrent = false,
                filePath = node.resolveFilePath(),
                block = block
            )
        )
    }

    fun todo(name: String) {
        val node = nodeProvider()
        node.addTest(
            JestTestCase(
                name = name,
                ancestors = node.ancestors(),
                timeoutMs = node.resolveDefaultTimeoutMs(5000L),
                retries = 0,
                modifier = JestTestModifier.TODO,
                concurrent = false,
                filePath = node.resolveFilePath(),
                block = null
            )
        )
    }

    fun <T> each(cases: Iterable<T>): JestEachBuilder<T> =
        JestEachBuilder(cases.toList(), modifier, concurrent = false, nodeProvider = nodeProvider)

    fun <T> each(vararg cases: T): JestEachBuilder<T> =
        JestEachBuilder(cases.toList(), modifier, concurrent = false, nodeProvider = nodeProvider)
}
