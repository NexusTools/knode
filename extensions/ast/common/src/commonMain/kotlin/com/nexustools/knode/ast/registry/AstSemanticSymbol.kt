package com.nexustools.knode.ast.registry

import com.nexustools.knode.ast.source.TextRange

/**
 * Compiler-extracted symbol metadata exposed by language plugins implementing [AstSemanticExtractor].
 */
data class AstSemanticSymbol(
    val name: String,
    val qualifiedName: String,
    val kind: String,
    val range: TextRange,
    val selectionRange: TextRange,
    val containerQualifiedName: String? = null,
    val typeText: String? = null,
    val returnType: String? = null,
    val parameterNames: List<String> = emptyList(),
    val parameterTypes: List<String?> = emptyList(),
    val superTypes: List<String> = emptyList(),
    val isMutable: Boolean = false,
    val isStatic: Boolean = false,
    val isAbstract: Boolean = false,
    val isAsync: Boolean = false,
    val visibility: String = "public",
    val docComment: String? = null,
    val signature: String? = null
)
