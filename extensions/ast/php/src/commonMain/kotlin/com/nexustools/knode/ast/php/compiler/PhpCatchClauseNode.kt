package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * A single `catch (Type1|Type2 [$e]) { ... }` clause inside a [PhpTryStmt].
 */
data class PhpCatchClauseNode(
    val types: List<String>,
    val variableName: String? = null,
    val body: List<PhpStatement>,
    override val range: TextRange
) : PhpCompilerNode {
    override val kind: String = "CatchClauseNode"
}
