package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Static method call expression (`Foo::bar(args)`).
 */
data class PhpStaticCallExpr(
    val target: PhpExpression,
    val name: String,
    val arguments: List<PhpArgumentNode>,
    override val range: TextRange,
    val isFirstClassCallable: Boolean = false
) : PhpExpression {
    override val kind: String = "StaticCallExpr"
}
