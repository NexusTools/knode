package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * `null` literal expression.
 */
data class PhpNullLit(
    val raw: String = "null",
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "NullLit"
}
