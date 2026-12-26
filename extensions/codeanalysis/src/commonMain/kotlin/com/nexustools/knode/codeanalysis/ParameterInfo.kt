package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.source.TextRange

/**
 * Parsed function, method, or constructor parameter descriptor.
 */
data class ParameterInfo(
    val name: String,
    val typeText: String? = null,
    val isOptional: Boolean = false,
    val isVariadic: Boolean = false,
    val defaultValue: String? = null,
    val selectionRange: TextRange = TextRange.EMPTY
)
