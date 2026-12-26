package com.nexustools.knode.aitooling.orchestrator

/**
 * Tool access level granted to an executor during [OrchestratorPhase.EXECUTING].
 */
enum class OrchestratorPermissionProfile {
    PROMPT_ONLY,
    READ_ONLY,
    EDIT,
    FULL
}
