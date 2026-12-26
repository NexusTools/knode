package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * `exit` / `die` expression (`exit`, `exit()`, `exit($expr)`).
 */
data class PhpExitExpr(
    val expression: PhpExpression? = null,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "ExitExpr"
}
