package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Generator `yield [$key =>] [$value]` expression.
 */
data class PhpYieldExpr(
    val key: PhpExpression? = null,
    val value: PhpExpression? = null,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "YieldExpr"
}
