package com.nexustools.knode.aitooling.providers

/**
 * Function name and JSON-encoded arguments inside an [AiToolCallEntry].
 */
data class AiToolCallFunction(
    val name: String,
    val arguments: String
)
