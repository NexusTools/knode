package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Interpolated double-quoted string, heredoc, or backtick shell-execution expression.
 */
data class PhpEncapsedStringExpr(
    val parts: List<PhpExpression>,
    val isBacktick: Boolean = false,
    val isHeredoc: Boolean = false,
    val isBinary: Boolean = false,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "EncapsedStringExpr"
}
