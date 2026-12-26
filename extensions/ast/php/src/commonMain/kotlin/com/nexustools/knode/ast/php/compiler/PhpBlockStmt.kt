package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Braced statement block (`{ ... }`).
 */
data class PhpBlockStmt(
    val statements: List<PhpStatement>,
    override val range: TextRange
) : PhpStatement {
    override val kind: String = "BlockStmt"
}
