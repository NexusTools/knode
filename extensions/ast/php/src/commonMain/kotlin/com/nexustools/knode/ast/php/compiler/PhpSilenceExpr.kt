package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Error-suppression expression (`@$expr`).
 */
data class PhpSilenceExpr(
    val expression: PhpExpression,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "SilenceExpr"
}
