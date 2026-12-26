package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * `for (init; cond; update) ...` statement (brace or colon/endfor syntax).
 */
data class PhpForStmt(
    val init: List<PhpExpression>,
    val condition: List<PhpExpression>,
    val update: List<PhpExpression>,
    val body: List<PhpStatement>,
    override val range: TextRange
) : PhpStatement {
    override val kind: String = "ForStmt"
}
