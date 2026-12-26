package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * `include`, `include_once`, `require`, `require_once` expression.
 */
data class PhpIncludeExpr(
    val includeKind: PhpIncludeKind,
    val expression: PhpExpression,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "IncludeExpr"
}
