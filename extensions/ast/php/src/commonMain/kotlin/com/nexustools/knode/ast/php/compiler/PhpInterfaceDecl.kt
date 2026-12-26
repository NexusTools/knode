package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Interface declaration.
 */
data class PhpInterfaceDecl(
    val name: String,
    val canonicalKey: String,
    val extendsNames: List<String> = emptyList(),
    val extendsCanonicalKeys: List<String> = emptyList(),
    val members: List<PhpClassMember> = emptyList(),
    val attributes: List<PhpAttributeNode> = emptyList(),
    override val range: TextRange
) : PhpStatement {
    override val kind: String = "InterfaceDecl"
}
