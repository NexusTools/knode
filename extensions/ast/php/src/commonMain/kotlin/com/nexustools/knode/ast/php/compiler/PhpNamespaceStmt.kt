package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Namespace declaration (`namespace Foo\Bar;` or braced `namespace Foo\Bar { ... }`).
 */
data class PhpNamespaceStmt(
    val name: String?,
    val canonicalKey: String?,
    val body: List<PhpStatement>? = null,
    override val range: TextRange
) : PhpStatement {
    override val kind: String = "NamespaceStmt"
}
