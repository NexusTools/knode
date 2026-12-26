package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Ternary / Elvis expression (`$cond ? $then : $else` or `$cond ?: $else`).
 */
data class PhpTernaryExpr(
    val condition: PhpExpression,
    val thenBranch: PhpExpression? = null,
    val elseBranch: PhpExpression,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "TernaryExpr"
}
