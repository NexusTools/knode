package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Qualified or unqualified identifier / constant name reference with precomputed [canonicalKey].
 */
data class PhpNameExpr(
    val name: String,
    val canonicalKey: String,
    val isFullyQualified: Boolean = false,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "NameExpr"
}
