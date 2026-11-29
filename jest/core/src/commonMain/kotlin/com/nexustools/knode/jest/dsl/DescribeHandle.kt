package com.nexustools.knode.jest.dsl

/**
 * Handle implementing `describe(name) { ... }`, `.only`, `.skip`, and `.each(...)`.
 */
class DescribeHandle internal constructor(
    private val modifier: JestTestModifier = JestTestModifier.NORMAL,
    private val parentNodeProvider: () -> JestSuiteNode? = { JestSuiteRegistry.currentNodeOrNull() }
) {
    val only: DescribeHandle
        get() = DescribeHandle(JestTestModifier.ONLY, parentNodeProvider)

    val skip: DescribeHandle
        get() = DescribeHandle(JestTestModifier.SKIP, parentNodeProvider)

    operator fun invoke(name: String, block: JestSuiteScope.() -> Unit): JestSuiteNode {
        val parent = parentNodeProvider()
        val node = JestSuiteNode(
            name = name,
            modifier = modifier,
            filePath = parent?.resolveFilePath(),
            parent = parent
        )
        if (parent != null) {
            parent.addChild(node)
        } else {
            JestSuiteRegistry.register(node)
        }
        JestSuiteRegistry.withScope(node) {
            JestSuiteScope(node).block()
        }
        return node
    }

    fun <T> each(cases: Iterable<T>): DescribeEachBuilder<T> =
        DescribeEachBuilder(cases.toList(), modifier, parentNodeProvider)

    fun <T> each(vararg cases: T): DescribeEachBuilder<T> =
        DescribeEachBuilder(cases.toList(), modifier, parentNodeProvider)
}
