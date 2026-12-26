package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Single property item inside a [PhpPropertyDecl] (supports multi-item `public int $a = 1, $b = 2;`).
 */
data class PhpPropertyItemNode(
    val name: String,
    val defaultValue: PhpExpression? = null,
    override val range: TextRange
) : PhpCompilerNode {
    override val kind: String = "PropertyItem"
}
