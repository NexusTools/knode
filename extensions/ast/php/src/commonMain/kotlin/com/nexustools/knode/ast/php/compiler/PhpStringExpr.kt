package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Decoded single-quoted, double-quoted, heredoc, or nowdoc string literal expression.
 */
data class PhpStringExpr(
    val value: String,
    val isBinary: Boolean = false,
    val isNowdoc: Boolean = false,
    val isHeredoc: Boolean = false,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "StringExpr"
}
