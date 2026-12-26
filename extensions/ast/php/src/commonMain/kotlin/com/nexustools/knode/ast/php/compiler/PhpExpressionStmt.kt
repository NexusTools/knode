package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Expression statement (`$a = 1;`).
 */
data class PhpExpressionStmt(
    val expression: PhpExpression,
    override val range: TextRange
) : PhpStatement {
    override val kind: String = "ExpressionStmt"
}
