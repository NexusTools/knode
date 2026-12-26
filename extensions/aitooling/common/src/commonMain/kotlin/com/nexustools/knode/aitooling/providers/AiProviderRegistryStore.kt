package com.nexustools.knode.aitooling.providers

internal expect object AiProviderRegistryStore {
    fun ensureInitialized()
    fun put(adapter: CustomAiServiceAdapter)
    fun remove(providerId: String): Boolean
    fun get(providerId: String): CustomAiServiceAdapter?
    fun all(): List<CustomAiServiceAdapter>
    fun clear()
}
