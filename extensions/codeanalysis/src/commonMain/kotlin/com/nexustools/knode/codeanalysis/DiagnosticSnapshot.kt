package com.nexustools.knode.codeanalysis

/**
 * Point-in-time snapshot of all diagnostics across workspace documents keyed by URI.
 */
data class DiagnosticSnapshot(
    val sequence: Long,
    val byUri: Map<String, List<LintDiagnostic>>
)
