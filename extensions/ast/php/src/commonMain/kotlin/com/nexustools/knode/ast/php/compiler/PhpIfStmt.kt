package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * `if (cond) ... [elseif ...] [else ...]` statement.
 */
data class PhpIfStmt(
    val condition: PhpExpression,
    val thenBranch: List<PhpStatement>,
    val elseBranch: List<PhpStatement>? = null,
    override val range: TextRange
) : PhpStatement {
    override val kind: String = "IfStmt"
}
