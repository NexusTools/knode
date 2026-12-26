package com.nexustools.knode.aitooling.providers

import com.nexustools.knode.aitooling.catalog.ModelInfo
import com.nexustools.knode.aitooling.config.AppConfig
import com.nexustools.knode.aitooling.config.ModelPricing
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.events.KNodeAbortSignal

/**
 * Programmatic adapter interface allowing provider modules and plugins to register AI service
 * providers across [AiProviderRegistry], [ProviderFactory], [ModelCatalog], [LmStudioAiClient],
 * and [AiLiveChatSession].
 */
interface CustomAiServiceAdapter {
    val providerId: String
    val displayName: String
    val defaultModel: String?
        get() = null
    val defaultBaseUrl: String?
        get() = null
    val requiresApiKey: Boolean
        get() = false
    val supportsBaseUrl: Boolean
        get() = false
    val fallbackModels: List<ModelInfo>
        get() = emptyList()
    val pricingEntries: Map<String, ModelPricing>
        get() = emptyMap()

    fun resolveBaseUrl(config: MultiProviderClientConfig): String? = null

    fun resolveApiKey(config: MultiProviderClientConfig): String? = null

    fun resolveModelName(config: MultiProviderClientConfig): String? = null

    fun createProvider(config: AppConfig): BaseAIProvider? = null

    fun createProvider(
        config: AppConfig,
        fetchModule: KNodeFetchModule
    ): BaseAIProvider? = createProvider(config)

    suspend fun fetchModels(
        apiKey: String? = null,
        baseUrl: String? = null,
        config: MultiProviderClientConfig? = null
    ): List<ModelInfo>? = null

    suspend fun fetchModels(
        apiKey: String? = null,
        baseUrl: String? = null,
        config: MultiProviderClientConfig? = null,
        fetchModule: KNodeFetchModule
    ): List<ModelInfo>? = fetchModels(apiKey, baseUrl, config)

    suspend fun streamToolChatCompletion(
        payload: AiStreamRequestPayload,
        config: MultiProviderClientConfig,
        onEvent: suspend (AiStreamEvent) -> Unit,
        signal: KNodeAbortSignal? = null
    ): Boolean = false

    suspend fun streamToolChatCompletion(
        payload: AiStreamRequestPayload,
        config: MultiProviderClientConfig,
        onEvent: suspend (AiStreamEvent) -> Unit,
        signal: KNodeAbortSignal? = null,
        fetchModule: KNodeFetchModule
    ): Boolean = streamToolChatCompletion(payload, config, onEvent, signal)
}
