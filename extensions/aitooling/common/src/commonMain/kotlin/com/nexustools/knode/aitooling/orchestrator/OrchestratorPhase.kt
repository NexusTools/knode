package com.nexustools.knode.aitooling.orchestrator

/**
 * Lifecycle phase of an [OrchestratorSessionEngine] run.
 */
enum class OrchestratorPhase {
    PLANNING,
    AWAITING_APPROVAL,
    EXECUTING,
    PLAN_REVIEW,
    COMPLETED,
    FAILED,
    CANCELLED
}
