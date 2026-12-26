package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Top-level or namespace `const FOO = 1, BAR = 2;` statement.
 */
data class PhpConstStmt(
    val items: List<PhpConstItemNode>,
    override val range: TextRange,
    val canonicalKey: String = ""
) : PhpStatement {
    override val kind: String = "ConstStmt"
}
