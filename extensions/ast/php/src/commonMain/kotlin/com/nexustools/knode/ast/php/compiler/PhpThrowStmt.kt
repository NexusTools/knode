package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * `throw $expr;` statement.
 */
data class PhpThrowStmt(
    val expression: PhpExpression,
    override val range: TextRange
) : PhpStatement {
    override val kind: String = "ThrowStmt"
}
