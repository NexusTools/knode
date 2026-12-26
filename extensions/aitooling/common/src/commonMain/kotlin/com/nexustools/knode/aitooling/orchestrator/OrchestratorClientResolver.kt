package com.nexustools.knode.aitooling.orchestrator

import com.nexustools.knode.aitooling.providers.AbstractAiStreamClient
import com.nexustools.knode.aitooling.tools.OpenAiToolSchema

/**
 * Resolves live streaming AI clients and availability checks for planner and executor model slots.
 */
interface OrchestratorClientResolver {
    suspend fun resolveClient(
        slot: OrchestratorModelSlot,
        thinkingLevel: OrchestratorThinkingLevel,
        systemPrompt: String,
        toolsSchema: List<OpenAiToolSchema>
    ): AbstractAiStreamClient<*>

    suspend fun isExecutorAvailable(slot: OrchestratorExecutorSlot): Boolean = slot.enabled
}
