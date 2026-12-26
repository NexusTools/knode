package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * `clone $obj` expression.
 */
data class PhpCloneExpr(
    val expression: PhpExpression,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "CloneExpr"
}
