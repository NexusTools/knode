package com.nexustools.knode.aitooling.orchestrator

/**
 * Single lint or compiler diagnostic returned by an [OrchestratorPostEditLintHook].
 */
data class OrchestratorLintDiagnostic(
    val filePath: String,
    val line: Int = 0,
    val column: Int = 0,
    val severity: String = "error",
    val message: String,
    val code: String? = null
)
