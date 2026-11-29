package com.nexustools.knode.conformance.nodejs

/**
 * Resolved `.status` expectations for a single upstream Node.js test under a [NodeHostEnvironment].
 */
data class NodeStatusClassification(
    val outcomes: Set<NodeStatusOutcome>,
    val isSlow: Boolean,
    val isSkip: Boolean,
    val isFlaky: Boolean,
    val allowsPass: Boolean,
    val allowsFail: Boolean
)
