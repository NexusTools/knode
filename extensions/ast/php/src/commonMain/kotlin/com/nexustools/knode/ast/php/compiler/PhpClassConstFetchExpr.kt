package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Class constant fetch expression (`Foo::BAR`, `Foo::class`, `$obj::{$name}`).
 */
data class PhpClassConstFetchExpr(
    val target: PhpExpression,
    val name: String,
    override val range: TextRange,
    val canonicalKey: String = ""
) : PhpExpression {
    override val kind: String = "ClassConstFetchExpr"
}
