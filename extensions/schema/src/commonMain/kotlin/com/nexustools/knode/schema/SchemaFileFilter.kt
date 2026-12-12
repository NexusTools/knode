package com.nexustools.knode.schema

/**
 * Cross-platform file-type filter definition for [StringFieldSpec] file-path pickers.
 */
data class SchemaFileFilter(
    val description: String,
    val extensions: List<String> = emptyList()
)
