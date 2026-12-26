package com.nexustools.knode.aitooling.providers

import com.nexustools.knode.aitooling.catalog.ModelCatalog
import com.nexustools.knode.aitooling.cost.CostCalculator
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Unified thread-safe global runtime registry for [CustomAiServiceAdapter]s.
 *
 * Provider plugin modules and `.jdp` plugins register/unregister adapters dynamically via
 * [register] / [unregister] (or [registerProvider] / [unregisterProvider]).
 */
object AiProviderRegistry {
    private val lock = KNodePlatformLock()

    init {
        AiProviderRegistryStore.ensureInitialized()
    }

    fun register(adapter: CustomAiServiceAdapter) {
        if (adapter.providerId.isBlank()) {
            throw KNodeException(
                message = "CustomAiServiceAdapter requires a non-empty providerId.",
                code = "ERR_INVALID_ARG_VALUE"
            )
        }
        lock.withLock {
            AiProviderRegistryStore.put(adapter)
        }
        if (adapter.fallbackModels.isNotEmpty()) {
            ModelCatalog.registerModels(adapter.providerId, adapter.fallbackModels)
        }
        if (adapter.pricingEntries.isNotEmpty()) {
            CostCalculator.registerPricing(adapter.pricingEntries)
        }
    }

    fun unregister(providerId: String): Boolean {
        val removed = lock.withLock {
            AiProviderRegistryStore.remove(providerId)
        }
        if (removed) {
            ModelCatalog.unregisterModels(providerId)
        }
        return removed
    }

    fun registerProvider(adapter: CustomAiServiceAdapter) {
        register(adapter)
    }

    fun unregisterProvider(providerId: String): Boolean = unregister(providerId)

    fun getProvider(providerId: String): CustomAiServiceAdapter? = lock.withLock {
        AiProviderRegistryStore.get(providerId)
    }

    fun getAllProviders(): List<CustomAiServiceAdapter> = lock.withLock {
        AiProviderRegistryStore.all()
    }

    fun clearCustomProviders() {
        val ids = lock.withLock {
            val existing = AiProviderRegistryStore.all().map { it.providerId }
            AiProviderRegistryStore.clear()
            existing
        }
        for (id in ids) {
            ModelCatalog.unregisterModels(id)
        }
    }
}
