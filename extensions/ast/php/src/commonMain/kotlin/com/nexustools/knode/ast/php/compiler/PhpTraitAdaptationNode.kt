package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Trait conflict-resolution or aliasing adaptation (`insteadof` / `as`).
 */
data class PhpTraitAdaptationNode(
    val traitName: String? = null,
    val traitCanonicalKey: String? = null,
    val methodName: String,
    val isInsteadof: Boolean = false,
    val insteadofTargets: List<String> = emptyList(),
    val aliasVisibility: String? = null,
    val aliasName: String? = null,
    override val range: TextRange
) : PhpCompilerNode {
    override val kind: String = "TraitAdaptation"
}
