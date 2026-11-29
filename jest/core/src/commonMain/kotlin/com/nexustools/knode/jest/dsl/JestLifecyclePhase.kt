package com.nexustools.knode.jest.dsl

/**
 * Lifecycle phase in which a [JestLifecycleHook] executes relative to suite tests.
 */
enum class JestLifecyclePhase {
    BEFORE_ALL,
    AFTER_ALL,
    BEFORE_EACH,
    AFTER_EACH
}
