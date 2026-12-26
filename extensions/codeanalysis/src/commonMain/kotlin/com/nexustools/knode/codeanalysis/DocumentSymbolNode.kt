package com.nexustools.knode.codeanalysis

/**
 * Hierarchical document outline node wrapping an [IndexedSymbol] and its member children.
 */
data class DocumentSymbolNode(
    val symbol: IndexedSymbol,
    val children: List<DocumentSymbolNode> = emptyList()
)
