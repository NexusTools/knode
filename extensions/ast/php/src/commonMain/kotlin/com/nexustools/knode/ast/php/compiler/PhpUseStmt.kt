package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Import `use` statement (`use Foo\Bar as Baz;`, `use function ...;`, `use const ...;`).
 */
data class PhpUseStmt(
    val useKind: String,
    val name: String,
    val canonicalKey: String,
    val alias: String? = null,
    override val range: TextRange,
    val aliases: List<PhpUseAliasNode> = emptyList()
) : PhpStatement {
    override val kind: String = "UseStmt"
}
