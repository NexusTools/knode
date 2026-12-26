package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * `eval($expr)` expression.
 */
data class PhpEvalExpr(
    val expression: PhpExpression,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "EvalExpr"
}
