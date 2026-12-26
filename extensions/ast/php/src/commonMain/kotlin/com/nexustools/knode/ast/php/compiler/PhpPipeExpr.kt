package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * PHP 8.5 pipe operator expression (`$x |> fn(...)`).
 */
data class PhpPipeExpr(
    val left: PhpExpression,
    val right: PhpExpression,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "PipeExpr"
}
