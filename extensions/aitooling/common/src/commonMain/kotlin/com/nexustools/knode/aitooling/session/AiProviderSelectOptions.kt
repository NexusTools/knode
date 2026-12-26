package com.nexustools.knode.aitooling.session

import com.nexustools.knode.aitooling.providers.AiProviderRegistry

/**
 * Enumerates registered AI providers from [AiProviderRegistry] for settings dropdowns and schema resolvers.
 */
object AiProviderSelectOptions {
    fun list(): List<AiProviderSelectOption> =
        AiProviderRegistry.getAllProviders().map { adapter ->
            AiProviderSelectOption(
                label = "${adapter.displayName} (${adapter.providerId})",
                value = adapter.providerId
            )
        }
}
