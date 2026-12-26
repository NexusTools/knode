package com.nexustools.knode.aitooling.providers

import com.nexustools.knode.aitooling.config.AppConfig
import com.nexustools.knode.aitooling.internal.KNodeModuleAccess
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.exception.KNodeException

/**
 * Factory creating [BaseAIProvider] instances dynamically via [AiProviderRegistry].
 */
object ProviderFactory {
    fun registerCustomProvider(adapter: CustomAiServiceAdapter) {
        AiProviderRegistry.register(adapter)
    }

    fun unregisterCustomProvider(providerId: String): Boolean =
        AiProviderRegistry.unregister(providerId)

    fun getRegisteredCustomProviders(): List<CustomAiServiceAdapter> =
        AiProviderRegistry.getAllProviders()

    fun createProvider(
        config: AppConfig,
        fetchModule: KNodeFetchModule = KNodeModuleAccess.fetch()
    ): BaseAIProvider {
        val active = config.activeProvider.trim()
        val adapter = AiProviderRegistry.getProvider(active)
            ?: if (active == "default") AiProviderRegistry.getProvider("lmstudio") else null
        if (adapter != null) {
            val provider = adapter.createProvider(config, fetchModule)
            if (provider != null) {
                return provider
            }
        }

        throw KNodeException(
            message = "Unsupported provider type: ${config.activeProvider}",
            code = "ERR_UNSUPPORTED_PROVIDER"
        )
    }
}
