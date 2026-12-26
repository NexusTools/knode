package com.nexustools.knode.ast.model

import com.nexustools.knode.ast.source.TextRange

/**
 * Hierarchical document outline symbol node with full declaration [range] and identifier [selectionRange].
 */
data class AstOutlineSymbol(
    val name: String,
    val detail: String?,
    val kind: AstOutlineSymbolKind,
    val range: TextRange,
    val selectionRange: TextRange,
    val children: List<AstOutlineSymbol> = emptyList()
)
