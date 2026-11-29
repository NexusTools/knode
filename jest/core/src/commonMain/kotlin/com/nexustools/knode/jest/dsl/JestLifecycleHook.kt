package com.nexustools.knode.jest.dsl

/**
 * Asynchronous lifecycle hook attached to a [JestSuiteNode].
 */
data class JestLifecycleHook(
    val phase: JestLifecyclePhase,
    val timeoutMs: Long = 5000L,
    val block: suspend () -> Unit
)
