package com.nexustools.knode.conformance.nodejs

/**
 * Complete conformance run report backing `build/reports/nodejs-conformance/manifest.json`
 * and strict baseline regression gating.
 */
data class NodeConformanceManifest(
    val generatedAtIso: String,
    val hostEnvironment: NodeHostEnvironment,
    val njsExecutablePath: String,
    val executionMode: String,
    val totalDiscoveredScripts: Int,
    val cctestFileCount: Int,
    val tierCounts: Map<NodeTestTier, Int>,
    val outcomeCounts: Map<NodeTestOutcomeKind, Int>,
    val results: List<NodeTestExecutionResult>,
    val regressions: List<String>
)
