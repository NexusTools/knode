package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Generator delegation `yield from $expr` expression.
 */
data class PhpYieldFromExpr(
    val expression: PhpExpression,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "YieldFromExpr"
}
