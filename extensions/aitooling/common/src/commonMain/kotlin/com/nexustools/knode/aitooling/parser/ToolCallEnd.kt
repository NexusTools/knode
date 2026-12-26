package com.nexustools.knode.aitooling.parser

/**
 * Event payload emitted when [ToolParser] completes a `tool_name(...)` invocation.
 */
data class ToolCallEnd(
    val id: String,
    val name: String,
    val args: String
)
