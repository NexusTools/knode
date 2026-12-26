package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Function, method, or callable invocation expression (`foo($a, name: $b)`).
 */
data class PhpCallExpr(
    val callee: PhpExpression,
    val arguments: List<PhpArgumentNode>,
    override val range: TextRange,
    val isFirstClassCallable: Boolean = false
) : PhpExpression {
    override val kind: String = "CallExpr"
}
