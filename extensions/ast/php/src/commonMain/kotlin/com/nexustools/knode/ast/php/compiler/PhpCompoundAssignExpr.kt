package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Compound assignment expression (`+=`, `-=`, `*=`, `/=`, `%=`, `**=`, `.=`, `&=`, `|=`, `^=`, `<<=`, `>>=`, `??=`).
 */
data class PhpCompoundAssignExpr(
    val target: PhpExpression,
    val operator: String,
    val value: PhpExpression,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "CompoundAssignExpr"
}
