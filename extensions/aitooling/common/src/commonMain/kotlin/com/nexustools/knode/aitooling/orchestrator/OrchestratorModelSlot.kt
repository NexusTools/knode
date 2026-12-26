package com.nexustools.knode.aitooling.orchestrator

/**
 * Common provider/model slot contract shared by planner and executor configurations.
 */
interface OrchestratorModelSlot {
    val providerType: String
    val providerConfigId: String?
    val modelId: String
    val customBaseUrl: String?
    val systemPromptOverride: String?
}
