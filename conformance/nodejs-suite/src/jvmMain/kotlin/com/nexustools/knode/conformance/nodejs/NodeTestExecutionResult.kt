package com.nexustools.knode.conformance.nodejs

/**
 * Execution outcome and diagnostic telemetry for a single upstream Node.js test script.
 */
data class NodeTestExecutionResult(
    val test: NodeDiscoveredTest,
    val outcome: NodeTestOutcomeKind,
    val exitCode: Int?,
    val durationMs: Long,
    val stdout: String,
    val stderr: String,
    val skipReason: String? = null,
    val failureMessage: String? = null
)
