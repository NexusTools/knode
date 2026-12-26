package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * `true` / `false` boolean literal expression.
 */
data class PhpBoolLit(
    val value: Boolean,
    val raw: String = if (value) "true" else "false",
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "BoolLit"
}
