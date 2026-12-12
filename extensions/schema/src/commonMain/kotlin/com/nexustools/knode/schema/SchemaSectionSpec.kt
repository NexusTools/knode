package com.nexustools.knode.schema

/**
 * Logical section or tab descriptor inside an [ObjectSchema].
 */
data class SchemaSectionSpec(
    val id: String,
    val title: String,
    val description: String? = null,
    val icon: String? = null
)
