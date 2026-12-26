package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * `label:` statement.
 */
data class PhpLabelStmt(
    val name: String,
    override val range: TextRange,
    val canonicalKey: String = ""
) : PhpStatement {
    override val kind: String = "LabelStmt"
}
