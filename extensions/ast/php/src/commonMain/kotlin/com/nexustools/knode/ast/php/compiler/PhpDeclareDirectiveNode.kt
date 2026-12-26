package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * A single `key = value` directive inside a `declare(...)` statement.
 */
data class PhpDeclareDirectiveNode(
    val name: String,
    val value: PhpExpression,
    override val range: TextRange,
    val canonicalKey: String = ""
) : PhpCompilerNode {
    override val kind: String = "DeclareDirectiveNode"
}
