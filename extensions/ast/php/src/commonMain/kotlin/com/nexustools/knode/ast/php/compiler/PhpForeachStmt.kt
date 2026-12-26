package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * `foreach ($expr as [$key =>] [&]$value) ...` statement (brace or colon/endforeach syntax).
 */
data class PhpForeachStmt(
    val expression: PhpExpression,
    val keyVar: PhpExpression? = null,
    val valueVar: PhpExpression,
    val byRef: Boolean = false,
    val body: List<PhpStatement>,
    override val range: TextRange
) : PhpStatement {
    override val kind: String = "ForeachStmt"
}
