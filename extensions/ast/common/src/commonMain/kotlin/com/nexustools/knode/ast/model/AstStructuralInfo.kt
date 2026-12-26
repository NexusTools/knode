package com.nexustools.knode.ast.model

/**
 * Aggregated structural metadata extracted from a parsed document.
 */
data class AstStructuralInfo(
    val foldingRanges: List<AstFoldingRange> = emptyList(),
    val bracketPairs: List<AstBracketPair> = emptyList(),
    val outlineSymbols: List<AstOutlineSymbol> = emptyList(),
    val imports: List<AstImportRef> = emptyList(),
    val exports: List<AstExportRef> = emptyList()
)
