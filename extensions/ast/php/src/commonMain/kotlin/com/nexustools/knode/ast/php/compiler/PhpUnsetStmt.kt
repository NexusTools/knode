package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * `unset($a, $b);` statement.
 */
data class PhpUnsetStmt(
    val variables: List<PhpExpression>,
    override val range: TextRange
) : PhpStatement {
    override val kind: String = "UnsetStmt"
}
