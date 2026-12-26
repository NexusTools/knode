package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Top-level or class constant declaration supporting multi-item `const A = 1, B = 2;`
 * and typed PHP 8.3+ class constants.
 */
data class PhpConstDecl(
    val visibility: String? = null,
    val isFinal: Boolean = false,
    val type: PhpTypeNode? = null,
    val items: List<PhpConstItemNode>,
    val attributes: List<PhpAttributeNode> = emptyList(),
    override val range: TextRange
) : PhpStatement, PhpClassMember {
    override val kind: String = "ConstDecl"
}
