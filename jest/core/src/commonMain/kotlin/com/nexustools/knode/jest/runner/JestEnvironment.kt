package com.nexustools.knode.jest.runner

import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.JestTestContext

/**
 * Pluggable environment lifecycle hook (used by integrations such as Robolectric or Swing sandboxes).
 */
interface JestEnvironment {
    val name: String

    suspend fun setupSuite(suite: JestSuiteNode) {}

    suspend fun teardownSuite(suite: JestSuiteNode) {}

    suspend fun setupTest(context: JestTestContext) {}

    suspend fun teardownTest(context: JestTestContext, outcome: JestTestOutcome?) {}
}
