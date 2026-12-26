package com.nexustools.knode.aitooling.parser

/**
 * Event payload emitted when [ToolParser] detects the start of a `tool_name(...)` call.
 */
data class ToolCallStart(
    val id: String,
    val name: String
)
