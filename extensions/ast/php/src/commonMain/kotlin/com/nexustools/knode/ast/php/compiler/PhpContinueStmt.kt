package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * `continue [expr];` statement.
 */
data class PhpContinueStmt(
    val level: PhpExpression? = null,
    override val range: TextRange
) : PhpStatement {
    override val kind: String = "ContinueStmt"
}
