package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * `goto label;` statement.
 */
data class PhpGotoStmt(
    val label: String,
    override val range: TextRange
) : PhpStatement {
    override val kind: String = "GotoStmt"
}
