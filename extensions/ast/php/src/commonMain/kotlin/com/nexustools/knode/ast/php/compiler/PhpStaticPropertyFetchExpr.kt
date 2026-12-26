package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Static property fetch expression (`Foo::$bar`).
 */
data class PhpStaticPropertyFetchExpr(
    val target: PhpExpression,
    val name: String,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "StaticPropertyFetchExpr"
}
