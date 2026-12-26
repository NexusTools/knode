package com.nexustools.knode.aitooling.orchestrator

import com.nexustools.knode.codecs.BinaryValue

/**
 * SPI hook for post-edit lint feedback injection and lint-clean completion gating inside
 * [OrchestratorSessionEngine] and [com.nexustools.knode.aitooling.subagent.SubagentSessionManager].
 */
interface OrchestratorPostEditLintHook {
    /**
     * Runs incremental lint/analysis after a mutating tool executes on [touchedPaths].
     */
    suspend fun onPostMutatingTool(
        toolName: String,
        args: BinaryValue,
        touchedPaths: List<String>
    ): OrchestratorPostEditLintResult

    /**
     * Verifies the workspace is lint-clean prior to executor completion when
     * [OrchestratorPolicy.requireCleanLintBeforeComplete] is enabled.
     */
    suspend fun checkWorkspaceClean(): OrchestratorPostEditLintResult
}
