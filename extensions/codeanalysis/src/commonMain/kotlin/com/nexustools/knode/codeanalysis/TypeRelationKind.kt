package com.nexustools.knode.codeanalysis

/**
 * Relationship kind connecting a subtype and supertype in [TypeHierarchyEdge].
 */
enum class TypeRelationKind {
    EXTENDS,
    IMPLEMENTS,
    MIXIN,
    CONFORMS
}
