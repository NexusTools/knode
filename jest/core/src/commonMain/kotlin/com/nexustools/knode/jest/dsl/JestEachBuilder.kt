package com.nexustools.knode.jest.dsl

/**
 * Builder returned by `it.each(...)` / `test.each(...)` / `it.concurrent.each(...)`
 * for parameterized test expansion with printf and `$prop` title formatting.
 */
class JestEachBuilder<T>(
    private val cases: List<T>,
    private val modifier: JestTestModifier,
    private val concurrent: Boolean,
    private val nodeProvider: () -> JestSuiteNode
) {
    operator fun invoke(
        name: String,
        timeoutMs: Long = 5000L,
        block: suspend JestTestContext.(T) -> Unit
    ) {
        val node = nodeProvider()
        val ancestors = node.ancestors()
        val resolvedTimeout = if (timeoutMs == 5000L) node.resolveDefaultTimeoutMs(5000L) else timeoutMs
        val retries = node.resolveRetryTimes()
        val filePath = node.resolveFilePath()
        cases.forEachIndexed { index, row ->
            val title = JestEachFormatter.formatTitle(name, row, index)
            node.addTest(
                JestTestCase(
                    name = title,
                    ancestors = ancestors,
                    timeoutMs = resolvedTimeout,
                    retries = retries,
                    modifier = modifier,
                    concurrent = concurrent,
                    filePath = filePath,
                    block = { block(row) }
                )
            )
        }
    }
}
