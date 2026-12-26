package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Inline HTML segment outside PHP tags.
 */
data class PhpInlineHtmlStmt(
    val value: String,
    override val range: TextRange
) : PhpStatement {
    override val kind: String = "InlineHtmlStmt"
}
