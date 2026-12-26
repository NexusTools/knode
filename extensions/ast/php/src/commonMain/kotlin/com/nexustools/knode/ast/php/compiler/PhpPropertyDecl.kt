package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Class/trait/interface property declaration supporting multi-item declarations,
 * PHP 8.4+ asymmetric visibility (`public private(set)`), and property hooks.
 */
data class PhpPropertyDecl(
    val visibility: String? = null,
    val setVisibility: String? = null,
    val isStatic: Boolean = false,
    val isReadonly: Boolean = false,
    val isAbstract: Boolean = false,
    val isFinal: Boolean = false,
    val type: PhpTypeNode? = null,
    val items: List<PhpPropertyItemNode>,
    val hooks: List<PhpPropertyHookNode> = emptyList(),
    val attributes: List<PhpAttributeNode> = emptyList(),
    override val range: TextRange
) : PhpClassMember {
    override val kind: String = "PropertyDecl"
}
