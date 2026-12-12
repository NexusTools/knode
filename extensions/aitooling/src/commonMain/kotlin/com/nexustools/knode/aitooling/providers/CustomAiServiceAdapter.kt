package com.nexustools.knode.aitooling.providers

import com.nexustools.knode.aitooling.auth.GoogleOAuthManager
import com.nexustools.knode.aitooling.catalog.ModelInfo
import com.nexustools.knode.aitooling.config.AppConfig
import com.nexustools.knode.events.KNodeAbortSignal

/**
 * Programmatic adapter interface allowing consumers to register custom AI service providers
 * across [ProviderFactory], [ModelCatalog], [LmStudioAiClient], and [AiLiveChatSession].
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

    fun createProvider(
        config: AppConfig,
        oauthManager: GoogleOAuthManager? = null
    ): BaseAIProvider? = null

    suspend fun fetchModels(
        apiKey: String? = null,
        baseUrl: String? = null,
        config: MultiProviderClientConfig? = null
    ): List<ModelInfo>? = null

    suspend fun streamToolChatCompletion(
        payload: AiStreamRequestPayload,
        config: MultiProviderClientConfig,
        onEvent: suspend (AiStreamEvent) -> Unit,
        signal: KNodeAbortSignal? = null
    ): Boolean = false
}
