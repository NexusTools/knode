package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * PHP 8.4+ property hook (`get { ... }`, `get => expr;`, `set(T $v) { ... }`).
 */
data class PhpPropertyHookNode(
    val name: String,
    val params: List<PhpParameterNode> = emptyList(),
    val body: List<PhpStatement>? = null,
    val exprBody: PhpExpression? = null,
    val byRef: Boolean = false,
    val isFinal: Boolean = false,
    val attributes: List<PhpAttributeNode> = emptyList(),
    override val range: TextRange
) : PhpCompilerNode {
    override val kind: String = "PropertyHook"
}
