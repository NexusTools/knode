package com.nexustools.knode.aitooling.catalog

import com.nexustools.knode.aitooling.cost.CostCalculator
import com.nexustools.knode.aitooling.internal.KNodeModuleAccess
import com.nexustools.knode.aitooling.providers.AiProviderRegistry
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.CancellationException

/**
 * Thread-safe dynamic model catalog providing fallback model metadata and delegating
 * live REST `/models` discovery to registered [AiProviderRegistry] adapters.
 */
object ModelCatalog {
    private val lock = KNodePlatformLock()
    private val registeredModels = LinkedHashMap<String, List<ModelInfo>>()

    fun registerModels(provider: String, models: List<ModelInfo>) {
        val key = provider.trim()
        if (key.isEmpty()) return
        lock.withLock {
            registeredModels[key] = models.toList()
        }
        CostCalculator.registerModelsPricing(models)
    }

    fun unregisterModels(provider: String) {
        val key = provider.trim()
        if (key.isEmpty()) return
        lock.withLock {
            registeredModels.remove(key)
        }
    }

    fun allRegisteredModels(): Map<String, List<ModelInfo>> {
        val out = LinkedHashMap<String, List<ModelInfo>>()
        lock.withLock {
            for ((k, v) in registeredModels) {
                out[k] = v.toList()
            }
        }
        for (adapter in AiProviderRegistry.getAllProviders()) {
            if (!out.containsKey(adapter.providerId) && adapter.fallbackModels.isNotEmpty()) {
                out[adapter.providerId] = adapter.fallbackModels
            }
        }
        return out
    }

    fun clearRegisteredModels() {
        lock.withLock {
            registeredModels.clear()
        }
    }

    fun getFallbackModels(provider: String): List<ModelInfo> {
        val adapter = AiProviderRegistry.getProvider(provider)
        if (adapter != null && adapter.fallbackModels.isNotEmpty()) {
            return adapter.fallbackModels
        }
        val catalogEntry = lock.withLock { registeredModels[provider] }
        if (!catalogEntry.isNullOrEmpty()) {
            return catalogEntry
        }
        return listOf(
            ModelInfo(
                id = "default-model",
                name = "Default Model",
                contextWindow = 32768,
                inputCostPer1M = 0.0,
                outputCostPer1M = 0.0
            )
        )
    }

    suspend fun fetchAvailableModels(
        provider: String,
        apiKey: String? = null,
        baseUrl: String? = null,
        fetchModule: KNodeFetchModule = KNodeModuleAccess.fetch()
    ): List<ModelInfo> {
        val fallbacks = getFallbackModels(provider)

        try {
            val adapter = AiProviderRegistry.getProvider(provider)
            if (adapter != null) {
                val liveModels = adapter.fetchModels(apiKey, baseUrl, null, fetchModule)
                if (!liveModels.isNullOrEmpty()) {
                    return liveModels
                }
                return fallbacks
            }
        } catch (err: Throwable) {
            if (err is CancellationException || err is Error) throw err
            KNodeModuleAccess.logger.warn("Failed to dynamically fetch models for $provider:", err.message ?: err.toString())
        }

        return fallbacks
    }
}
