package com.nexustools.knode.codeanalysis

/**
 * Complete per-file semantic analysis output produced by a [SemanticAnalyzer].
 */
data class FileSemanticModel(
    val uri: String,
    val languageId: String,
    val contentHash: String,
    val packageOrNamespace: String? = null,
    val symbols: List<IndexedSymbol> = emptyList(),
    val references: List<SymbolReference> = emptyList(),
    val imports: List<ImportBinding> = emptyList(),
    val exports: List<ExportBinding> = emptyList(),
    val callEdges: List<CallEdge> = emptyList(),
    val typeEdges: List<TypeHierarchyEdge> = emptyList(),
    val symbolTable: SymbolTable,
    val astDiagnostics: List<LintDiagnostic> = emptyList(),
    val localDiagnostics: List<LintDiagnostic> = emptyList(),
    val inlayHints: List<InlayHint> = emptyList(),
    val semanticTokens: List<SemanticToken> = emptyList()
)
