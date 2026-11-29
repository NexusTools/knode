package com.nexustools.knode.jest.dsl

/**
 * Tree node representing a root `jestSuite(...)` or nested `describe(...)` block.
 */
class JestSuiteNode(
    val name: String,
    val modifier: JestTestModifier = JestTestModifier.NORMAL,
    val filePath: String? = null,
    val parent: JestSuiteNode? = null
) {
    val hooks: MutableList<JestLifecycleHook> = mutableListOf()
    val tests: MutableList<JestTestCase> = mutableListOf()
    val children: MutableList<JestSuiteNode> = mutableListOf()

    var defaultTimeoutMs: Long? = null
    var retryTimes: Int? = null

    fun ancestors(): List<String> {
        val parentAncestors = parent?.ancestors() ?: emptyList()
        return if (name.isEmpty()) parentAncestors else parentAncestors + name
    }

    fun resolveFilePath(): String? = filePath ?: parent?.resolveFilePath()

    fun resolveDefaultTimeoutMs(fallback: Long): Long =
        defaultTimeoutMs ?: parent?.resolveDefaultTimeoutMs(fallback) ?: fallback

    fun resolveRetryTimes(): Int =
        retryTimes ?: parent?.resolveRetryTimes() ?: 0

    fun addHook(hook: JestLifecycleHook) {
        hooks.add(hook)
    }

    fun addTest(testCase: JestTestCase) {
        tests.add(testCase)
    }

    fun addChild(child: JestSuiteNode) {
        children.add(child)
    }

    fun hasAnyOnly(): Boolean {
        if (modifier == JestTestModifier.ONLY) return true
        if (tests.any { it.modifier == JestTestModifier.ONLY }) return true
        return children.any { it.hasAnyOnly() }
    }

    fun countTests(): Int = tests.size + children.sumOf { it.countTests() }
}
