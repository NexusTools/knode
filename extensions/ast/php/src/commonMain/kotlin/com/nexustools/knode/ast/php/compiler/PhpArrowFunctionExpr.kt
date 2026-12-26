package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * PHP 7.4+ arrow function expression (`[static] fn[&](params)[: returnType] => expr`).
 */
data class PhpArrowFunctionExpr(
    val isStatic: Boolean = false,
    val byRef: Boolean = false,
    val params: List<PhpParameterNode>,
    val returnType: PhpTypeNode? = null,
    val body: PhpExpression,
    val attributes: List<PhpAttributeNode> = emptyList(),
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "ArrowFunctionExpr"
}
