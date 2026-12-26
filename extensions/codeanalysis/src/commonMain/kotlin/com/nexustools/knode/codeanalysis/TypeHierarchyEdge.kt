package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.source.TextRange

/**
 * Subtype-to-supertype inheritance or conformance edge.
 */
data class TypeHierarchyEdge(
    val subTypeId: String,
    val subTypeName: String,
    val superTypeName: String,
    val superTypeId: String?,
    val uri: String,
    val range: TextRange,
    val relation: TypeRelationKind
)
