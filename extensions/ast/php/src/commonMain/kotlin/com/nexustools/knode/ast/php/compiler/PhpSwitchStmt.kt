package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * `switch ($expr) { case ...: ... default: ... }` statement (brace or colon/endswitch syntax).
 */
data class PhpSwitchStmt(
    val expression: PhpExpression,
    val cases: List<PhpSwitchCaseNode>,
    override val range: TextRange
) : PhpStatement {
    override val kind: String = "SwitchStmt"
}
