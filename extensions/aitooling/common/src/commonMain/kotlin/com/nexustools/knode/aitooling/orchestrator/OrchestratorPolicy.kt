package com.nexustools.knode.aitooling.orchestrator

/**
 * Execution governance, loop bounds, stall detection, lint gating, and fallback policy for [OrchestratorSessionEngine].
 */
data class OrchestratorPolicy(
    val requireUserApprovalBeforeExecute: Boolean = false,
    val maxPlanningTurns: Int = 8,
    val maxExecutorTurnsBeforePlanReview: Int = 16,
    val consecutiveIdenticalToolCallLimit: Int = 4,
    val defaultFallbackExecutorId: String? = null,
    val allowParallelExecutorFanOut: Boolean = true,
    val requireCleanLintBeforeComplete: Boolean = false
)
