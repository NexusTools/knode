package com.nexustools.knode.jest.dsl

/**
 * Builder returned by `describe.each(...)` for parameterized suite expansion.
 */
class DescribeEachBuilder<T>(
    private val cases: List<T>,
    private val modifier: JestTestModifier,
    private val parentNodeProvider: () -> JestSuiteNode?
) {
    operator fun invoke(name: String, block: JestSuiteScope.(T) -> Unit): List<JestSuiteNode> {
        val created = mutableListOf<JestSuiteNode>()
        cases.forEachIndexed { index, row ->
            val title = JestEachFormatter.formatTitle(name, row, index)
            val parent = parentNodeProvider()
            val node = JestSuiteNode(
                name = title,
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
                val scope = JestSuiteScope(node)
                scope.block(row)
            }
            created.add(node)
        }
        return created
    }
}
