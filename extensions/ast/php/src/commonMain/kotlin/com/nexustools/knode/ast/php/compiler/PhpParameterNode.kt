package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Function/method/closure/arrow-function parameter node (supports PHP 8.0+ promotion,
 * PHP 8.4+ asymmetric visibility, attributes, variadic, by-ref, and defaults).
 */
data class PhpParameterNode(
    val name: String,
    val type: PhpTypeNode? = null,
    val defaultValue: PhpExpression? = null,
    val byRef: Boolean = false,
    val isVariadic: Boolean = false,
    val visibility: String? = null,
    val setVisibility: String? = null,
    val isReadonly: Boolean = false,
    val attributes: List<PhpAttributeNode> = emptyList(),
    val hooks: List<PhpPropertyHookNode> = emptyList(),
    override val range: TextRange
) : PhpCompilerNode {
    override val kind: String = "Parameter"
}
