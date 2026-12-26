package com.nexustools.knode.ast.model

import com.nexustools.knode.ast.source.TextRange

/**
 * Module or file import reference extracted from an AST.
 */
data class AstImportRef(
    val specifier: String,
    val range: TextRange,
    val alias: String? = null,
    val isWildcard: Boolean = false,
    val isTypeOnly: Boolean = false
)
