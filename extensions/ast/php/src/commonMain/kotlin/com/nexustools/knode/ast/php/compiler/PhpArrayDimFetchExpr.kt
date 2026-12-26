package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Array/offset access expression (`$a[$i]` or `$a[]`).
 */
data class PhpArrayDimFetchExpr(
    val target: PhpExpression,
    val dim: PhpExpression? = null,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "ArrayDimFetchExpr"
}
