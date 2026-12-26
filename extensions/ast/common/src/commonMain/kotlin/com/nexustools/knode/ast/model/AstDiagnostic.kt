package com.nexustools.knode.ast.model

import com.nexustools.knode.ast.source.TextRange

/**
 * Diagnostic emitted during lexing or parsing.
 */
data class AstDiagnostic(
    val range: TextRange,
    val severity: AstDiagnosticSeverity,
    val code: String,
    val message: String,
    val expectedTokens: List<String> = emptyList()
)
