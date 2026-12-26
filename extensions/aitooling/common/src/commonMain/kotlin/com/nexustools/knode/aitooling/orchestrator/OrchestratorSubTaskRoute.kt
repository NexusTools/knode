package com.nexustools.knode.aitooling.orchestrator

/**
 * Individual sub-task routing entry emitted inside an [OrchestratorPlanDecision] for parallel
 * or multi-mode executor fan-out.
 */
data class OrchestratorSubTaskRoute(
    val id: String,
    val title: String,
    val plan: String,
    val executorId: String,
    val executorThinkingLevel: OrchestratorThinkingLevel,
    val permissionProfile: OrchestratorPermissionProfile,
    val executorMode: String = OrchestratorExecutorMode.DEFAULT_PROGRAMMER_MODE_ID
)
