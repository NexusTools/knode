package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Binary operator expression (`+`, `-`, `*`, `.`, `==`, `===`, `??`, `&&`, `||`, etc.).
 */
data class PhpBinaryExpr(
    val left: PhpExpression,
    val operator: String,
    val right: PhpExpression,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "BinaryExpr"
}
