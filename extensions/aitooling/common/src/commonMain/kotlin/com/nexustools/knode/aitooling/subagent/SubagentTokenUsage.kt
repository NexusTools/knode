package com.nexustools.knode.aitooling.subagent

/**
 * Accumulated token consumption tracked for a [SubagentInstance].
 */
data class SubagentTokenUsage(
    val inputTokens: Int = 0,
    val outputTokens: Int = 0
)
