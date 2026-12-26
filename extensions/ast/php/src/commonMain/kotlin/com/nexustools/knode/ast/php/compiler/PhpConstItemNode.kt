package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Single constant item inside a [PhpConstDecl] (supports multi-item `const A = 1, B = 2;`).
 */
data class PhpConstItemNode(
    val name: String,
    val canonicalKey: String,
    val value: PhpExpression,
    override val range: TextRange
) : PhpCompilerNode {
    override val kind: String = "ConstItem"
}
