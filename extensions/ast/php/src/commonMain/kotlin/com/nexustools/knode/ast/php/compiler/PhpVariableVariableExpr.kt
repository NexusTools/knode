package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Variable variable expression (`$$a` or `${$expr}`).
 */
data class PhpVariableVariableExpr(
    val nameExpression: PhpExpression,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "VariableVariableExpr"
}
