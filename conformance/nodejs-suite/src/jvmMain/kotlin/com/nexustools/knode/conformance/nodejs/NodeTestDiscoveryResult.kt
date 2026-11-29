package com.nexustools.knode.conformance.nodejs

import java.io.File

/**
 * Complete discovery inventory across all 21 executable directories (and `cctest`) in `extern/node/test`.
 */
data class NodeTestDiscoveryResult(
    val testRoot: File,
    val hostEnvironment: NodeHostEnvironment,
    val tests: List<NodeDiscoveredTest>,
    val countsBySuite: Map<String, Int>,
    val countsByTier: Map<NodeTestTier, Int>,
    val cctestFileCount: Int
)
