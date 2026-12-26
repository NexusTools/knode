package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * `use TraitA, TraitB { ... }` inside a class/trait/enum body.
 */
data class PhpTraitUseStmt(
    val traits: List<String>,
    val adaptations: List<PhpTraitAdaptationNode> = emptyList(),
    override val range: TextRange
) : PhpClassMember {
    override val kind: String = "TraitUseStmt"
}
