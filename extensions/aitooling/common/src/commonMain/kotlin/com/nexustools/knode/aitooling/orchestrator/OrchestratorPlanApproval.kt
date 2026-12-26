package com.nexustools.knode.aitooling.orchestrator

/**
 * Caller decision returned from user approval gating prior to [OrchestratorPhase.EXECUTING].
 */
data class OrchestratorPlanApproval(
    val approved: Boolean,
    val overriddenExecutorId: String? = null,
    val overriddenThinkingLevel: OrchestratorThinkingLevel? = null,
    val feedback: String? = null
)
