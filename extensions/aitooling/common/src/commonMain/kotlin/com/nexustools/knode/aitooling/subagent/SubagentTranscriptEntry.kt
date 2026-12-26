package com.nexustools.knode.aitooling.subagent

/**
 * Single recorded conversation or tool-execution entry in a [SubagentInstance] transcript.
 */
data class SubagentTranscriptEntry(
    val timestampMs: Long,
    val role: String,
    val content: String,
    val toolName: String? = null
)
