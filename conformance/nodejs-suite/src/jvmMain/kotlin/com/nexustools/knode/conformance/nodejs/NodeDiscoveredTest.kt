package com.nexustools.knode.conformance.nodejs

import java.io.File

/**
 * Metadata for a single discovered script in `extern/node/test`.
 */
data class NodeDiscoveredTest(
    val id: String,
    val suite: String,
    val tier: NodeTestTier,
    val moduleFamily: String,
    val relativePath: String,
    val scriptFile: File,
    val expectedOutFile: File?,
    val stdinFile: File?,
    val flags: List<String>,
    val parallel: Boolean,
    val isKnownIssue: Boolean,
    val isHelperModule: Boolean,
    val statusClassification: NodeStatusClassification
)
