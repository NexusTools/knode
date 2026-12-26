package com.nexustools.knode.aitooling.config

/**
 * Active custom target selector (`activeTargetId`) for custom OpenAI or Claude endpoints.
 */
data class CustomProviderSelection(
    val activeTargetId: String = ""
)
