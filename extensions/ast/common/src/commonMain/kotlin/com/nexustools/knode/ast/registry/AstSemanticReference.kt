package com.nexustools.knode.ast.registry

import com.nexustools.knode.ast.source.TextRange

/**
 * Compiler-extracted symbol reference exposed by language plugins implementing [AstSemanticExtractor].
 */
data class AstSemanticReference(
    val name: String,
    val qualifier: String? = null,
    val kind: String,
    val range: TextRange,
    val argumentCount: Int? = null,
    val isWrite: Boolean = false
)
