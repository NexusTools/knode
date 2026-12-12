package com.nexustools.knode.aitooling.providers

import com.nexustools.knode.aitooling.config.AppConfig
import com.nexustools.knode.aitooling.config.GeminiOAuthTokens
import com.nexustools.knode.codecs.BinaryValue

/**
 * Flattened multi-provider configuration consumed by [AbstractAiStreamClient] and [LmStudioAiClient].
 */
data class MultiProviderClientConfig(
    val activeProvider: String? = null,
    val lmStudioUrl: String? = null,
    val aiModel: String? = null,
    val openaiApiKey: String? = null,
    val openaiModel: String? = null,
    val claudeApiKey: String? = null,
    val claudeModel: String? = null,
    val geminiApiKey: String? = null,
    val geminiModel: String? = null,
    val geminiOAuthTokens: GeminiOAuthTokens? = null,
    val grokApiKey: String? = null,
    val grokModel: String? = null,
    val customOpenAiBaseUrl: String? = null,
    val customOpenAiApiKey: String? = null,
    val customOpenAiModel: String? = null,
    val customClaudeBaseUrl: String? = null,
    val customClaudeApiKey: String? = null,
    val customClaudeModel: String? = null,
    val extra: Map<String, BinaryValue> = emptyMap()
) {
    companion object {
        fun fromAppConfig(config: AppConfig): MultiProviderClientConfig {
            val activeOpenAiTarget = config.customOpenAITargets
                .firstOrNull { it.id == config.customOpenAI.activeTargetId }
                ?: config.customOpenAITargets.firstOrNull()
            val activeClaudeTarget = config.customClaudeTargets
                .firstOrNull { it.id == config.customClaude.activeTargetId }
                ?: config.customClaudeTargets.firstOrNull()

            return MultiProviderClientConfig(
                activeProvider = config.activeProvider.takeIf { it.isNotBlank() },
                lmStudioUrl = config.lmStudioTarget.baseUrl.takeIf { it.isNotBlank() },
                aiModel = config.lmStudioTarget.model.takeIf { it.isNotBlank() },
                openaiApiKey = config.openai.apiKey.takeIf { it.isNotBlank() },
                openaiModel = config.openai.model.takeIf { it.isNotBlank() },
                claudeApiKey = config.claude.apiKey.takeIf { it.isNotBlank() },
                claudeModel = config.claude.model.takeIf { it.isNotBlank() },
                geminiApiKey = config.gemini.apiKey.takeIf { it.isNotBlank() },
                geminiModel = config.gemini.model.takeIf { it.isNotBlank() },
                geminiOAuthTokens = config.gemini.oauthTokens,
                grokApiKey = config.grok.apiKey.takeIf { it.isNotBlank() },
                grokModel = config.grok.model.takeIf { it.isNotBlank() },
                customOpenAiBaseUrl = activeOpenAiTarget?.baseUrl?.takeIf { it.isNotBlank() },
                customOpenAiApiKey = activeOpenAiTarget?.apiKey?.takeIf { it.isNotBlank() },
                customOpenAiModel = activeOpenAiTarget?.model?.takeIf { it.isNotBlank() },
                customClaudeBaseUrl = activeClaudeTarget?.baseUrl?.takeIf { it.isNotBlank() },
                customClaudeApiKey = activeClaudeTarget?.apiKey?.takeIf { it.isNotBlank() },
                customClaudeModel = activeClaudeTarget?.model?.takeIf { it.isNotBlank() },
                extra = config.extra
            )
        }
    }
}
