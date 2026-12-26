package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.source.TextRange

/**
 * Exported declaration or module re-export within a file.
 */
data class ExportBinding(
    val uri: String,
    val name: String,
    val isDefault: Boolean = false,
    val sourceSpecifier: String? = null,
    val range: TextRange = TextRange.EMPTY,
    val targetSymbolId: String? = null
)
