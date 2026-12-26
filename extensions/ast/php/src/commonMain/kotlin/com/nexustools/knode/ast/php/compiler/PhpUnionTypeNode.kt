package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Union PHP type (`A|B|C`), including DNF types containing [PhpIntersectionTypeNode] members.
 */
data class PhpUnionTypeNode(
    val types: List<PhpTypeNode>,
    override val range: TextRange
) : PhpTypeNode {
    override val kind: String = "UnionType"
}
