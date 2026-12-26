package com.nexustools.knode.aitooling.orchestrator

/**
 * Configuration of a Tier-2 Executor model slot inside an [OrchestratorProfile]'s executor pool.
 */
data class OrchestratorExecutorSlot(
    val executorId: String,
    val displayName: String,
    override val providerType: String,
    override val providerConfigId: String? = null,
    override val modelId: String,
    override val customBaseUrl: String? = null,
    val routingDescription: String,
    val complexityTier: OrchestratorComplexityTier,
    val costTier: OrchestratorCostTier,
    val supportedThinkingLevels: List<OrchestratorThinkingLevel> = listOf(OrchestratorThinkingLevel.NONE),
    val capabilities: OrchestratorExecutorCapabilities = OrchestratorExecutorCapabilities(),
    val enabled: Boolean = true,
    val fallbackExecutorId: String? = null,
    override val systemPromptOverride: String? = null,
    val supportedModes: Set<String> = emptySet()
) : OrchestratorModelSlot {
    fun supportsMode(modeId: String): Boolean =
        supportedModes.isEmpty() || supportedModes.any { it.equals(modeId.trim(), ignoreCase = true) }
}
