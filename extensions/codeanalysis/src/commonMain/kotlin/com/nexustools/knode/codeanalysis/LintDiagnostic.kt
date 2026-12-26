package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.source.TextRange

/**
 * Structured syntax, semantic, or external tool diagnostic with optional quick-fix actions.
 */
data class LintDiagnostic(
    val uri: String,
    val range: TextRange,
    val severity: LintSeverity,
    val code: String,
    val message: String,
    val source: String = "knode-codeanalysis",
    val relatedLocations: List<DocumentLocation> = emptyList(),
    val quickFixes: List<CodeAction> = emptyList()
)
