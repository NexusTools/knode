package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * `$obj instanceof ClassName` expression.
 */
data class PhpInstanceofExpr(
    val expression: PhpExpression,
    val classExpr: PhpExpression,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "InstanceofExpr"
}
