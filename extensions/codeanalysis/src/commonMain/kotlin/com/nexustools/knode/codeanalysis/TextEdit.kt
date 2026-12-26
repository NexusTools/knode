package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.source.TextRange

/**
 * Single range replacement within a text document.
 */
data class TextEdit(
    val range: TextRange,
    val newText: String
)
