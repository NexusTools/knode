package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * PHP 8.0+ `match ($subject) { ... }` expression.
 */
data class PhpMatchExpr(
    val condition: PhpExpression,
    val arms: List<PhpMatchArmNode>,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "MatchExpr"
}
