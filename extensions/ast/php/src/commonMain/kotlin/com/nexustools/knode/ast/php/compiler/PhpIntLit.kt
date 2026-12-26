package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Integer literal expression (decimal, hex, octal, binary).
 */
data class PhpIntLit(
    val raw: String,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "IntLit"
}
