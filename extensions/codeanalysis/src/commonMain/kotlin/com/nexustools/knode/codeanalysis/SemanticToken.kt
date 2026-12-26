package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.source.TextRange

/**
 * Resolved semantic highlight token for an identifier, type, or declaration span.
 */
data class SemanticToken(
    val range: TextRange,
    val type: SemanticTokenType,
    val modifiers: Set<SemanticTokenModifier> = emptySet()
)
