package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * `print $expr` expression.
 */
data class PhpPrintExpr(
    val expression: PhpExpression,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "PrintExpr"
}
