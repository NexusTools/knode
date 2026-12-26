package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * `echo expr1, expr2;` or `<?= expr ?>` statement.
 */
data class PhpEchoStmt(
    val expressions: List<PhpExpression>,
    val isShortTag: Boolean = false,
    override val range: TextRange
) : PhpStatement {
    override val kind: String = "EchoStmt"
}
