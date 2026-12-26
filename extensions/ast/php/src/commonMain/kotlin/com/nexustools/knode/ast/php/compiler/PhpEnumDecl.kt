package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * PHP 8.1+ enum declaration (unit or backed `enum Foo: string`).
 */
data class PhpEnumDecl(
    val name: String,
    val canonicalKey: String,
    val backingType: PhpTypeNode? = null,
    val implementsNames: List<String> = emptyList(),
    val implementsCanonicalKeys: List<String> = emptyList(),
    val members: List<PhpClassMember> = emptyList(),
    val attributes: List<PhpAttributeNode> = emptyList(),
    override val range: TextRange
) : PhpStatement {
    override val kind: String = "EnumDecl"
}
