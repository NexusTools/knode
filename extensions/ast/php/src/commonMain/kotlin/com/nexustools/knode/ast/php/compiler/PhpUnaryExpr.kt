package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Prefix or postfix unary operator expression.
 */
data class PhpUnaryExpr(
    val operator: String,
    val operand: PhpExpression,
    val isPostfix: Boolean = false,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "UnaryExpr"
}
