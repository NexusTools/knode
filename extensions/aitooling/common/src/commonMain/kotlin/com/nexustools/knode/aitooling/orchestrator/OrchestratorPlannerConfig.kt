package com.nexustools.knode.aitooling.orchestrator

/**
 * Configuration for the Tier-1 Planner model.
 *
 * The user specifies only the provider/model and its supported thinking levels; the Planner
 * starts at [defaultStartingThinkingLevel] (defaulting to [OrchestratorThinkingLevel.LOW])
 * and adapts its own thinking effort dynamically via `set_thinking_level`.
 */
data class OrchestratorPlannerConfig(
    override val providerType: String,
    override val providerConfigId: String? = null,
    override val modelId: String,
    val supportedThinkingLevels: List<OrchestratorThinkingLevel> = listOf(
        OrchestratorThinkingLevel.LOW,
        OrchestratorThinkingLevel.MEDIUM,
        OrchestratorThinkingLevel.HIGH
    ),
    override val customBaseUrl: String? = null,
    override val systemPromptOverride: String? = null
) : OrchestratorModelSlot {
    val defaultStartingThinkingLevel: OrchestratorThinkingLevel
        get() = when {
            OrchestratorThinkingLevel.LOW in supportedThinkingLevels -> OrchestratorThinkingLevel.LOW
            else -> supportedThinkingLevels
                .sortedBy { it.rank }
                .firstOrNull { it != OrchestratorThinkingLevel.NONE }
                ?: OrchestratorThinkingLevel.NONE
        }
}
