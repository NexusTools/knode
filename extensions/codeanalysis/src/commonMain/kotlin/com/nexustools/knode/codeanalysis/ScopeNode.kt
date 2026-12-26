package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.source.TextRange

/**
 * Single lexical scope node inside a document's hierarchical scope tree.
 */
data class ScopeNode(
    val id: Int,
    val parentId: Int?,
    val kind: ScopeKind,
    val name: String?,
    val range: TextRange,
    val symbolIds: List<String> = emptyList()
)
