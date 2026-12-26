package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Call or attribute argument (optionally named, optionally unpacked with `...`).
 */
data class PhpArgumentNode(
    val value: PhpExpression,
    val name: String? = null,
    val isUnpacked: Boolean = false,
    override val range: TextRange
) : PhpCompilerNode {
    override val kind: String = "Argument"
}
