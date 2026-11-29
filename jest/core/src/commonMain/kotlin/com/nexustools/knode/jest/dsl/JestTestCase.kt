package com.nexustools.knode.jest.dsl

/**
 * Individual test case descriptor within a [JestSuiteNode].
 */
data class JestTestCase(
    val name: String,
    val ancestors: List<String>,
    val timeoutMs: Long = 5000L,
    val retries: Int = 0,
    val modifier: JestTestModifier = JestTestModifier.NORMAL,
    val concurrent: Boolean = false,
    val filePath: String? = null,
    val block: (suspend JestTestContext.() -> Unit)? = null
) {
    val fullName: String
        get() = if (ancestors.isEmpty()) name else (ancestors + name).joinToString(" > ")
}
