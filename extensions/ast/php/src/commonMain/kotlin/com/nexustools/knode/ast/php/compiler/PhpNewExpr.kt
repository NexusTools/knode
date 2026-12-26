package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Object instantiation expression (`new Foo($a)`).
 */
data class PhpNewExpr(
    val classExpr: PhpExpression,
    val arguments: List<PhpArgumentNode>,
    override val range: TextRange,
    val anonymousClass: PhpClassDecl? = null
) : PhpExpression {
    override val kind: String = "NewExpr"
}
