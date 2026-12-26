package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * A single arm inside a PHP 8.0+ [PhpMatchExpr] (`cond1, cond2 => body` or `default => body`).
 */
data class PhpMatchArmNode(
    val conditions: List<PhpExpression>?,
    val body: PhpExpression,
    override val range: TextRange
) : PhpCompilerNode {
    override val kind: String = "MatchArmNode"
}
