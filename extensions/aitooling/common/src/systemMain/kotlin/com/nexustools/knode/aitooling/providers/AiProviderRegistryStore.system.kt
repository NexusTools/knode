package com.nexustools.knode.aitooling.providers

internal actual object AiProviderRegistryStore {
    private val customAdapters = LinkedHashMap<String, CustomAiServiceAdapter>()

    actual fun ensureInitialized() {}

    actual fun put(adapter: CustomAiServiceAdapter) {
        customAdapters[adapter.providerId] = adapter
    }

    actual fun remove(providerId: String): Boolean =
        customAdapters.remove(providerId) != null

    actual fun get(providerId: String): CustomAiServiceAdapter? =
        customAdapters[providerId]

    actual fun all(): List<CustomAiServiceAdapter> =
        customAdapters.values.toList()

    actual fun clear() {
        customAdapters.clear()
    }
}
