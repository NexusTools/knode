package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Scalar literal expression (int, float, bool, null, magic constant).
 */
data class PhpLiteralExpr(
    val literalKind: String,
    val raw: String,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "LiteralExpr"
}
