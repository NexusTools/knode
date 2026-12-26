package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * `return [expr];` statement.
 */
data class PhpReturnStmt(
    val value: PhpExpression? = null,
    override val range: TextRange
) : PhpStatement {
    override val kind: String = "ReturnStmt"
}
