package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * `while (cond) ...` statement (brace or colon/endwhile syntax).
 */
data class PhpWhileStmt(
    val condition: PhpExpression,
    val body: List<PhpStatement>,
    override val range: TextRange
) : PhpStatement {
    override val kind: String = "WhileStmt"
}
