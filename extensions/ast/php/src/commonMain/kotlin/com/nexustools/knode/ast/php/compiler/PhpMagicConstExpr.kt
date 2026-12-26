package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Magic constant expression (`__LINE__`, `__FILE__`, `__DIR__`, `__FUNCTION__`, `__CLASS__`, `__TRAIT__`, `__METHOD__`, `__NAMESPACE__`, `__PROPERTY__`).
 */
data class PhpMagicConstExpr(
    val name: String,
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "MagicConstExpr"
}
