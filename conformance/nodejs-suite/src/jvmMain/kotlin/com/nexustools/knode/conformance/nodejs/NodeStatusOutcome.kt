package com.nexustools.knode.conformance.nodejs

/**
 * Individual outcome tokens appearing in upstream Node.js `.status` rule definitions.
 */
enum class NodeStatusOutcome {
    PASS,
    FAIL,
    CRASH,
    TIMEOUT,
    SKIP,
    SLOW,
    FLAKY,
    OKAY,
    DONTCARE
}
