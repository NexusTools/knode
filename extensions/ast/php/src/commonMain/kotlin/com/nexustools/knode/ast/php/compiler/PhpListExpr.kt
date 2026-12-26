package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * `list($a, $b)` destructuring expression.
 */
data class PhpListExpr(
    val items: List<PhpArrayItemNode?>,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "ListExpr"
}
