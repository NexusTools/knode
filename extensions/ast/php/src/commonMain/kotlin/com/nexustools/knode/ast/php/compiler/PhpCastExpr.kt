package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Type cast expression (`(int) $x`, `(string) $x`, `(array) $x`, etc.).
 */
data class PhpCastExpr(
    val castType: String,
    val expression: PhpExpression,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "CastExpr"
}
