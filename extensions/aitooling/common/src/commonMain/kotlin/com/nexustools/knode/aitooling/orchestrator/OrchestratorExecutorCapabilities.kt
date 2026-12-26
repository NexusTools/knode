package com.nexustools.knode.aitooling.orchestrator

/**
 * Capability and safety constraints advertised by an [OrchestratorExecutorSlot].
 */
data class OrchestratorExecutorCapabilities(
    val supportsToolCalling: Boolean = true,
    val supportsVision: Boolean = false,
    val maxContextTokens: Int = 32768,
    val allowedPermissionProfiles: Set<OrchestratorPermissionProfile> = setOf(
        OrchestratorPermissionProfile.PROMPT_ONLY,
        OrchestratorPermissionProfile.READ_ONLY,
        OrchestratorPermissionProfile.EDIT,
        OrchestratorPermissionProfile.FULL
    ),
    val excludedPathPatterns: List<String> = emptyList(),
    val priorityWeight: Int = 100
)
