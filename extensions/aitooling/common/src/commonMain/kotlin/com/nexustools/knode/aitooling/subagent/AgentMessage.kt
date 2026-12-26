package com.nexustools.knode.aitooling.subagent

/**
 * Directed message exchanged between coordinator and subagents over [AgentMessageBus].
 */
data class AgentMessage(
    val id: String,
    val senderId: String,
    val recipientId: String,
    val content: String,
    val timestampMs: Long,
    val kind: AgentMessageKind = AgentMessageKind.MESSAGE
)
