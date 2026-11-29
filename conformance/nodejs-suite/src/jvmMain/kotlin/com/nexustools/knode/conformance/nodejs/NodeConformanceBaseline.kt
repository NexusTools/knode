package com.nexustools.knode.conformance.nodejs

/**
 * Ratchet baseline storing previously passing test IDs to reject regressions immediately.
 */
data class NodeConformanceBaseline(
    val passingTestIds: Set<String> = emptySet(),
    val minTier1PassCount: Int = 0
)
