package com.nexustools.knode.aitooling.orchestrator

/**
 * Routing and execution plan emitted by the Tier-1 Planner via `exit_plan_mode`.
 */
data class OrchestratorPlanDecision(
    val plan: String,
    val executorId: String,
    val executorThinkingLevel: OrchestratorThinkingLevel,
    val routingReason: String,
    val permissionProfile: OrchestratorPermissionProfile,
    val reviewAfterSteps: Int? = null,
    val subTasks: List<OrchestratorSubTaskRoute> = emptyList(),
    val executorMode: String = OrchestratorExecutorMode.DEFAULT_PROGRAMMER_MODE_ID
)
