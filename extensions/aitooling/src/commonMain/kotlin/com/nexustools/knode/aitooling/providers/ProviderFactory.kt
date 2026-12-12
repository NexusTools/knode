package com.nexustools.knode.aitooling.providers

import com.nexustools.knode.aitooling.auth.GoogleOAuthManager
import com.nexustools.knode.aitooling.config.AppConfig
import com.nexustools.knode.aitooling.internal.KNodeModuleAccess
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.exception.KNodeException

/**
 * Factory creating [BaseAIProvider] instances from [AppConfig] and custom [AiProviderRegistry] adapters.
 */
object ProviderFactory {
    fun registerCustomProvider(adapter: CustomAiServiceAdapter) {
        AiProviderRegistry.registerProvider(adapter)
    }

    fun unregisterCustomProvider(providerId: String): Boolean =
        AiProviderRegistry.unregisterProvider(providerId)

    fun getRegisteredCustomProviders(): List<CustomAiServiceAdapter> =
        AiProviderRegistry.getAllProviders()

    fun createProvider(
        config: AppConfig,
        oauthManager: GoogleOAuthManager? = null,
        fetchModule: KNodeFetchModule = KNodeModuleAccess.fetch()
    ): BaseAIProvider {
        val active = config.activeProvider.trim()
        val customAdapter = AiProviderRegistry.getProvider(active)
        if (customAdapter != null) {
            val customProvider = customAdapter.createProvider(config, oauthManager)
            if (customProvider != null) {
                return customProvider
            }
        }

        val pricing = config.customPricing
        return when (active) {
            "default", "lmstudio" -> {
                val target = config.lmStudioTarget
                LMStudioProvider(target.baseUrl, target.model, pricing, fetchModule)
            }
            "openai" -> OpenAIProvider(config.openai.apiKey, config.openai.model, pricing, fetchModule = fetchModule)
            "claude" -> ClaudeProvider(config.claude.apiKey, config.claude.model, pricing, fetchModule = fetchModule)
            "gemini" -> GeminiProvider(config.gemini, oauthManager, pricing, isGoogleOne = false, fetchModule = fetchModule)
            "gemini-googleone" -> GeminiProvider(config.gemini, oauthManager, pricing, isGoogleOne = true, fetchModule = fetchModule)
            "grok" -> GrokProvider(config.grok.apiKey, config.grok.model, pricing, fetchModule = fetchModule)
            "custom-openai" -> {
                val target = config.customOpenAITargets.firstOrNull { it.id == config.customOpenAI.activeTargetId }
                    ?: config.customOpenAITargets.firstOrNull()
                CustomOpenAIProvider(
                    baseUrl = target?.baseUrl.orEmpty(),
                    apiKey = target?.apiKey.orEmpty(),
                    model = target?.model.orEmpty(),
                    customPricing = pricing,
                    fetchModule = fetchModule
                )
            }
            "custom-claude" -> {
                val target = config.customClaudeTargets.firstOrNull { it.id == config.customClaude.activeTargetId }
                    ?: config.customClaudeTargets.firstOrNull()
                CustomClaudeProvider(
                    baseUrl = target?.baseUrl.orEmpty(),
                    apiKey = target?.apiKey.orEmpty(),
                    model = target?.model.orEmpty(),
                    customPricing = pricing,
                    fetchModule = fetchModule
                )
            }
            else -> throw KNodeException(
                message = "Unsupported provider type: ${config.activeProvider}",
                code = "ERR_UNSUPPORTED_PROVIDER"
            )
        }
    }
}
