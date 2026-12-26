package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * A single `case expr:` or `default:` clause inside a [PhpSwitchStmt].
 */
data class PhpSwitchCaseNode(
    val condition: PhpExpression?,
    val body: List<PhpStatement>,
    override val range: TextRange
) : PhpCompilerNode {
    override val kind: String = "SwitchCaseNode"
}
