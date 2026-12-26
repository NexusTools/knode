package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Floating-point literal expression.
 */
data class PhpFloatLit(
    val raw: String,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "FloatLit"
}
