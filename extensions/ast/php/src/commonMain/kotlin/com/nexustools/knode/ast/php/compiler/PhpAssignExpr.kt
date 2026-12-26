package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Assignment or compound assignment expression (`=`, `+=`, `%=`, `**=`, `&=`, `|=`, `^=`, `<<=`, `>>=`, `??=`, etc.).
 */
data class PhpAssignExpr(
    val target: PhpExpression,
    val operator: String,
    val value: PhpExpression,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "AssignExpr"
}
