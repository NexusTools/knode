package com.nexustools.knode.aitooling.providers

/**
 * Partial function name/arguments delta inside an [AiToolCallDelta].
 */
data class AiToolCallDeltaFunction(
    val name: String? = null,
    val arguments: String? = null
)
