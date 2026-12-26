package com.nexustools.knode.ast.model

import com.nexustools.knode.ast.source.TextRange

/**
 * Exported declaration or re-export extracted from an AST.
 */
data class AstExportRef(
    val name: String,
    val range: TextRange,
    val isDefault: Boolean = false,
    val sourceSpecifier: String? = null
)
