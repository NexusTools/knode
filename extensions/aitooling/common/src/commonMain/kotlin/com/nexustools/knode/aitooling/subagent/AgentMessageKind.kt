package com.nexustools.knode.aitooling.subagent

/**
 * Classification of messages routed over [AgentMessageBus].
 */
enum class AgentMessageKind {
    TASK,
    MESSAGE,
    REPLY,
    STATUS,
    SYSTEM
}
