package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * `isset($a, $b, ...)` expression.
 */
data class PhpIssetExpr(
    val expressions: List<PhpExpression>,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "IssetExpr"
}
