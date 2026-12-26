package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Array literal expression (`[...]` or `array(...)`).
 */
data class PhpArrayExpr(
    val items: List<PhpArrayItemNode>,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "ArrayExpr"
}
