package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Variable reference (`$foo`).
 */
data class PhpVariableExpr(
    val name: String,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "VariableExpr"
}
