package com.nexustools.knode.ast.source

/**
 * Resolved file path, 1-based line/column bounds, and 0-based character offsets for a span.
 */
data class SourceSpan(
    val file: String,
    val startLine: Int,
    val startColumn: Int,
    val endLine: Int,
    val endColumn: Int,
    val startOffset: Int,
    val endOffset: Int
) {
    val range: TextRange
        get() = TextRange.of(startOffset, endOffset)
}
