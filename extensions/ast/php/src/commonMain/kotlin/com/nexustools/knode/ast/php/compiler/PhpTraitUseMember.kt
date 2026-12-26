package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Trait `use TraitA, TraitB { ... }` declaration inside a class/trait/enum body.
 */
data class PhpTraitUseMember(
    val traits: List<String>,
    val traitCanonicalKeys: List<String>,
    val adaptations: List<PhpTraitAdaptationNode> = emptyList(),
    override val range: TextRange
) : PhpClassMember {
    override val kind: String = "TraitUse"
}
