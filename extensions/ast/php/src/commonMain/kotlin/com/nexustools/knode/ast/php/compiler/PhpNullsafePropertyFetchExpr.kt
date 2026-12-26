package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * PHP 8.0+ nullsafe property fetch expression (`$obj?->prop`).
 */
data class PhpNullsafePropertyFetchExpr(
    val target: PhpExpression,
    val name: String,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "NullsafePropertyFetchExpr"
}
