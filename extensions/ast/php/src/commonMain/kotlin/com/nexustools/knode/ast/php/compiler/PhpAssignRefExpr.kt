package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Assignment by reference (`$a =& $b`).
 */
data class PhpAssignRefExpr(
    val target: PhpExpression,
    val value: PhpExpression,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "AssignRefExpr"
}
