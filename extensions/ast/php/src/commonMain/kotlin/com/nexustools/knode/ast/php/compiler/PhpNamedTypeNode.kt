package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Qualified or builtin PHP type name (e.g. `int`, `string`, `Foo\Bar`, `self`, `static`).
 */
data class PhpNamedTypeNode(
    val name: String,
    val canonicalKey: String,
    val isFullyQualified: Boolean = false,
    override val range: TextRange
) : PhpTypeNode {
    override val kind: String = "NamedType"
}
