package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Intersection PHP type (`A&B`).
 */
data class PhpIntersectionTypeNode(
    val types: List<PhpTypeNode>,
    override val range: TextRange
) : PhpTypeNode {
    override val kind: String = "IntersectionType"
}
