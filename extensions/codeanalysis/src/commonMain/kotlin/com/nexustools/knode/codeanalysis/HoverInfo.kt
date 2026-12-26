package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.source.TextRange

/**
 * Rich hover tooltip payload including formatted signature, inferred type, and documentation.
 */
data class HoverInfo(
    val contents: String,
    val range: TextRange,
    val symbol: IndexedSymbol? = null
)
