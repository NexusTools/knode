package com.nexustools.knode.aitooling.orchestrator

/**
 * Final outcome summary returned by [OrchestratorSessionEngine.run].
 */
data class OrchestratorRunResult(
    val phase: OrchestratorPhase,
    val finalResponse: String,
    val planHistory: List<OrchestratorPlanDecision>,
    val executedTurns: Int,
    val plannerThinkingChanges: Int,
    val totalInputTokens: Int,
    val totalOutputTokens: Int,
    val errorMessage: String? = null
)
