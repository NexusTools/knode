package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Instance method call expression (`$obj->method(args)`).
 */
data class PhpMethodCallExpr(
    val target: PhpExpression,
    val name: String,
    val arguments: List<PhpArgumentNode>,
    override val range: TextRange,
    val isFirstClassCallable: Boolean = false
) : PhpExpression {
    override val kind: String = "MethodCallExpr"
}
