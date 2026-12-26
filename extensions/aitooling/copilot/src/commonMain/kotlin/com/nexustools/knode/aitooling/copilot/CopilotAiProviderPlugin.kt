package com.nexustools.knode.aitooling.copilot

import com.nexustools.knode.aitooling.catalog.ModelCatalog
import com.nexustools.knode.aitooling.providers.AiProviderRegistry
import com.nexustools.knode.nulllogger.NullLogger

/**
 * Built-in provider plugin registering the VS Code GitHub Copilot Chat adapter (`"copilot"`)
 * and default model catalog entries into [AiProviderRegistry] and [ModelCatalog].
 */
object CopilotAiProviderPlugin {
    private val logger = NullLogger("aitooling", "copilot")

    val copilotAdapter: CopilotAiServiceAdapter = CopilotAiServiceAdapter()

    fun register() {
        AiProviderRegistry.register(copilotAdapter)
        ModelCatalog.registerModels("copilot", CopilotAiServiceAdapter.DEFAULT_FALLBACK_MODELS)
        logger.debug("Registered CopilotAiProviderPlugin (copilot)")
    }
}
