package com.nexustools.knode.ast.model

import com.nexustools.knode.ast.source.TextRange

/**
 * Matched opening and closing delimiter pair for bracket matching and rainbow coloring.
 */
data class AstBracketPair(
    val openRange: TextRange,
    val closeRange: TextRange,
    val openChar: Char,
    val closeChar: Char
)
