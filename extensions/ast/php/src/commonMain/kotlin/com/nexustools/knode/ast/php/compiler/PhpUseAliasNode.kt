package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * A single `Foo\Bar as Baz` entry inside a `use` statement.
 */
data class PhpUseAliasNode(
    val useKind: String,
    val name: String,
    val alias: String? = null,
    override val range: TextRange,
    val canonicalKey: String = ""
) : PhpCompilerNode {
    override val kind: String = "UseAliasNode"
}
