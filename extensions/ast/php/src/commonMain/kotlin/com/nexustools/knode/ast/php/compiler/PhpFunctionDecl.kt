package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Named function declaration.
 */
data class PhpFunctionDecl(
    val name: String,
    val canonicalKey: String,
    val returnsByRef: Boolean = false,
    val params: List<PhpParameterNode> = emptyList(),
    val returnType: PhpTypeNode? = null,
    val body: List<PhpStatement> = emptyList(),
    val attributes: List<PhpAttributeNode> = emptyList(),
    override val range: TextRange
) : PhpStatement {
    override val kind: String = "FunctionDecl"
}
