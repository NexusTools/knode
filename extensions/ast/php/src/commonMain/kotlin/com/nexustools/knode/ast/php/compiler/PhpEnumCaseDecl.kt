package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * PHP 8.1+ enum case declaration (`case Foo;` or `case Foo = 'bar';`).
 */
data class PhpEnumCaseDecl(
    val name: String,
    val canonicalKey: String,
    val value: PhpExpression? = null,
    val attributes: List<PhpAttributeNode> = emptyList(),
    override val range: TextRange
) : PhpClassMember {
    override val kind: String = "EnumCaseDecl"
}
