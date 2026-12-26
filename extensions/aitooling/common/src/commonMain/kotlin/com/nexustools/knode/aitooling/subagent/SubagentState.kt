package com.nexustools.knode.aitooling.subagent

/**
 * Lifecycle state of a [SubagentInstance].
 */
enum class SubagentState {
    RUNNING,
    WAITING,
    IDLE,
    BLOCKED,
    COMPLETED,
    FAILED,
    KILLED
}
