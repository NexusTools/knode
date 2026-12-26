package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * PHP 8.0+ attribute (`#[Attr(arg1, name: arg2)]`).
 */
data class PhpAttributeNode(
    val name: String,
    val canonicalKey: String,
    val arguments: List<PhpArgumentNode>,
    override val range: TextRange
) : PhpCompilerNode {
    override val kind: String = "Attribute"
}
