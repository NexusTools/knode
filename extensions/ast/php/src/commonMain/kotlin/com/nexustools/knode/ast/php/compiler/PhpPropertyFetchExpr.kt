package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Property fetch expression (`$obj->prop`, `$obj?->prop`).
 */
data class PhpPropertyFetchExpr(
    val target: PhpExpression,
    val propertyName: String,
    val isNullsafe: Boolean = false,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "PropertyFetchExpr"
}
