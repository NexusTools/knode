package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Array literal entry (`value` or `key => value`, optionally unpacked with `...`).
 */
data class PhpArrayItemNode(
    val key: PhpExpression? = null,
    val value: PhpExpression,
    val isUnpacked: Boolean = false,
    val byRef: Boolean = false,
    override val range: TextRange
) : PhpCompilerNode {
    override val kind: String = "ArrayItem"
}
