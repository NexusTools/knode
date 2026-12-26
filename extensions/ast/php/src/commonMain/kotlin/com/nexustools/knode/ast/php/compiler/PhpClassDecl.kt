package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Class declaration (regular, abstract, final, readonly).
 */
data class PhpClassDecl(
    val name: String,
    val canonicalKey: String,
    val isAbstract: Boolean = false,
    val isFinal: Boolean = false,
    val isReadonly: Boolean = false,
    val extendsName: String? = null,
    val extendsCanonicalKey: String? = null,
    val implementsNames: List<String> = emptyList(),
    val implementsCanonicalKeys: List<String> = emptyList(),
    val members: List<PhpClassMember> = emptyList(),
    val attributes: List<PhpAttributeNode> = emptyList(),
    override val range: TextRange
) : PhpStatement {
    override val kind: String = "ClassDecl"
}
