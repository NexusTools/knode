package com.nexustools.knode.aitooling.orchestrator

/**
 * Outcome returned by [OrchestratorPostEditLintHook] after a mutating tool or prior to completion.
 */
data class OrchestratorPostEditLintResult(
    val clean: Boolean,
    val summary: String = "",
    val diagnostics: List<OrchestratorLintDiagnostic> = emptyList()
)
