package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Single/double/heredoc/nowdoc string literal expression.
 */
data class PhpStringLit(
    val value: String,
    val raw: String,
    val isBinary: Boolean = false,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "StringLit"
}
