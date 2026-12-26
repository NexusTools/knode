package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * An `elseif (cond) ...` branch inside a [PhpIfStmt].
 */
data class PhpElseIfNode(
    val condition: PhpExpression,
    val body: List<PhpStatement>,
    override val range: TextRange
) : PhpCompilerNode {
    override val kind: String = "ElseIfNode"
}
