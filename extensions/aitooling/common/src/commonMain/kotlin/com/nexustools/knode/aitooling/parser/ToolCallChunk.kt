package com.nexustools.knode.aitooling.parser

/**
 * Event payload emitted as argument characters stream into [ToolParser].
 */
data class ToolCallChunk(
    val id: String,
    val chunk: String
)
