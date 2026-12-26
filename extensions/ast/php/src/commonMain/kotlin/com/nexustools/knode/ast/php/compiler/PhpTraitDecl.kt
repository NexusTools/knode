package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Trait declaration.
 */
data class PhpTraitDecl(
    val name: String,
    val canonicalKey: String,
    val members: List<PhpClassMember> = emptyList(),
    val attributes: List<PhpAttributeNode> = emptyList(),
    override val range: TextRange
) : PhpStatement {
    override val kind: String = "TraitDecl"
}
