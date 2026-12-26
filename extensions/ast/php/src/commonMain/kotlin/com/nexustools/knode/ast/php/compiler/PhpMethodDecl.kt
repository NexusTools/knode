package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Method declaration inside a class, interface, trait, or enum.
 */
data class PhpMethodDecl(
    val name: String,
    val canonicalKey: String,
    val visibility: String? = null,
    val isStatic: Boolean = false,
    val isAbstract: Boolean = false,
    val isFinal: Boolean = false,
    val returnsByRef: Boolean = false,
    val params: List<PhpParameterNode> = emptyList(),
    val returnType: PhpTypeNode? = null,
    val body: List<PhpStatement>? = null,
    val attributes: List<PhpAttributeNode> = emptyList(),
    override val range: TextRange
) : PhpClassMember {
    override val kind: String = "MethodDecl"
}
