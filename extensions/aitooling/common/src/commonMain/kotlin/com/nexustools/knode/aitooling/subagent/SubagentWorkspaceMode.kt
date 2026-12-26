package com.nexustools.knode.aitooling.subagent

/**
 * Workspace isolation / sharing strategy for a spawned subagent.
 */
enum class SubagentWorkspaceMode {
    INHERIT,
    SHARE,
    BRANCH
}
