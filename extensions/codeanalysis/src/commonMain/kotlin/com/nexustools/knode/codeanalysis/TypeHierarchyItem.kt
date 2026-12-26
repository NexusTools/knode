package com.nexustools.knode.codeanalysis

/**
 * Type hierarchy tree node linking a type [symbol] to resolved [parents] and [children].
 */
data class TypeHierarchyItem(
    val symbol: IndexedSymbol,
    val parents: List<TypeHierarchyItem> = emptyList(),
    val children: List<TypeHierarchyItem> = emptyList()
)
