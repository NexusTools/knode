package com.nexustools.knode.conformance.nodejs

/**
 * Final conformance outcome recorded for every discovered upstream Node.js test script.
 */
enum class NodeTestOutcomeKind {
    PASS,
    FAIL,
    TIMEOUT,
    EXPECTED_KNOWN_ISSUE,
    UPSTREAM_PLATFORM_SKIP,
    ABI_EXTERNAL
}
