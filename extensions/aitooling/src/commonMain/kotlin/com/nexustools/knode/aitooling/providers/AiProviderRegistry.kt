package com.nexustools.knode.aitooling.providers

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Thread-safe global registry for custom programmatic [CustomAiServiceAdapter]s.
 */
object AiProviderRegistry {
    private val lock = KNodePlatformLock()
    private val customAdapters = LinkedHashMap<String, CustomAiServiceAdapter>()

    fun registerProvider(adapter: CustomAiServiceAdapter) {
        if (adapter.providerId.isBlank()) {
            throw KNodeException(
                message = "CustomAiServiceAdapter requires a non-empty providerId.",
                code = "ERR_INVALID_ARG_VALUE"
            )
        }
        lock.withLock {
            customAdapters[adapter.providerId] = adapter
        }
    }

    fun unregisterProvider(providerId: String): Boolean = lock.withLock {
        customAdapters.remove(providerId) != null
    }

    fun getProvider(providerId: String): CustomAiServiceAdapter? = lock.withLock {
        customAdapters[providerId]
    }

    fun getAllProviders(): List<CustomAiServiceAdapter> = lock.withLock {
        customAdapters.values.toList()
    }

    fun clearCustomProviders() {
        lock.withLock {
            customAdapters.clear()
        }
    }
}
