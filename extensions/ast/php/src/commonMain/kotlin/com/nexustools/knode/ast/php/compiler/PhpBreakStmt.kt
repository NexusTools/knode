package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * `break [expr];` statement.
 */
data class PhpBreakStmt(
    val level: PhpExpression? = null,
    override val range: TextRange
) : PhpStatement {
    override val kind: String = "BreakStmt"
}
