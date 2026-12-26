package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Expression statement (`$a = 1;`).
 */
data class PhpExprStmt(
    val expr: PhpExpression,
    override val range: TextRange
) : PhpStatement {
    override val kind: String = "ExprStmt"
}
