package com.nexustools.knode.aitooling.catalog

/**
 * Reasoning/thinking parameter descriptor for a catalog model entry.
 */
data class ModelThinkingConfig(
    val parameterName: String,
    val supportedValues: List<String>,
    val default: String? = null
)
