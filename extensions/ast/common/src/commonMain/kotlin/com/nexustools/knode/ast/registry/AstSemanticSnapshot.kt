package com.nexustools.knode.ast.registry

import com.nexustools.knode.ast.model.AstDiagnostic

/**
 * Snapshot of compiler-extracted symbols, references, and diagnostics for a single [SourceDocument].
 */
data class AstSemanticSnapshot(
    val symbols: List<AstSemanticSymbol> = emptyList(),
    val references: List<AstSemanticReference> = emptyList(),
    val diagnostics: List<AstDiagnostic> = emptyList()
)
