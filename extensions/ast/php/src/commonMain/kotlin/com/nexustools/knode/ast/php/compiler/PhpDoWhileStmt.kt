package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * `do ... while (cond);` statement.
 */
data class PhpDoWhileStmt(
    val body: List<PhpStatement>,
    val condition: PhpExpression,
    override val range: TextRange
) : PhpStatement {
    override val kind: String = "DoWhileStmt"
}
