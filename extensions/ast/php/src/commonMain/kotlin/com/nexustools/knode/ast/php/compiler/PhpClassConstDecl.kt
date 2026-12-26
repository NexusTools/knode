package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Class/interface/enum constant declaration (`public const string FOO = 'bar';`).
 */
data class PhpClassConstDecl(
    val modifiers: Set<String>,
    val type: PhpTypeNode? = null,
    val items: List<PhpConstItemNode>,
    val attributes: List<PhpAttributeNode> = emptyList(),
    override val range: TextRange,
    val canonicalKey: String = ""
) : PhpClassMember {
    override val kind: String = "ClassConstDecl"
}
