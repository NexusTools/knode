package com.nexustools.knode.aitooling.subagent

/**
 * Blueprint defining a reusable subagent type in [SubagentRegistry].
 */
data class SubagentDefinition(
    val typeName: String,
    val description: String,
    val systemPrompt: String = "",
    val readOnly: Boolean = false,
    val allowedTools: Set<String> = emptySet(),
    val allowNestedSubagents: Boolean = false
)
