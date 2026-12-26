package com.nexustools.knode.ast.model

import com.nexustools.knode.ast.source.TextRange

/**
 * Collapsible folding span with resolved 1-based [startLine]/[endLine] bounds.
 */
data class AstFoldingRange(
    val range: TextRange,
    val startLine: Int,
    val endLine: Int,
    val kind: AstFoldingKind,
    val placeholder: String = "..."
)
