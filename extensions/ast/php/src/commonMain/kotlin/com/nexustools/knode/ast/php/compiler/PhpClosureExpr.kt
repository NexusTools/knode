package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Anonymous function / closure expression (`[static] function[&](params) [use (...)] [: returnType] { ... }`).
 */
data class PhpClosureExpr(
    val isStatic: Boolean = false,
    val byRef: Boolean = false,
    val params: List<PhpParameterNode>,
    val uses: List<PhpClosureUseNode> = emptyList(),
    val returnType: PhpTypeNode? = null,
    val body: List<PhpStatement>,
    val attributes: List<PhpAttributeNode> = emptyList(),
    override val range: TextRange
) : PhpExpression {
    override val kind: String = "ClosureExpr"
}
