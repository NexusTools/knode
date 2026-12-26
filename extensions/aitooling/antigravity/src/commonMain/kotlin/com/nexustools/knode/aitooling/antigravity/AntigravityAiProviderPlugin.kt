package com.nexustools.knode.aitooling.antigravity

import com.nexustools.knode.aitooling.catalog.ModelCatalog
import com.nexustools.knode.aitooling.catalog.ModelInfo
import com.nexustools.knode.aitooling.catalog.ModelThinkingConfig
import com.nexustools.knode.aitooling.config.AppConfig
import com.nexustools.knode.aitooling.providers.AiProviderRegistry
import com.nexustools.knode.aitooling.providers.AiStreamEvent
import com.nexustools.knode.aitooling.providers.AiStreamRequestPayload
import com.nexustools.knode.aitooling.providers.BaseAIProvider
import com.nexustools.knode.aitooling.providers.ChatHistoryItem
import com.nexustools.knode.aitooling.providers.CustomAiServiceAdapter
import com.nexustools.knode.aitooling.providers.MultiProviderClientConfig
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.nulllogger.NullLogger
import kotlinx.coroutines.CancellationException

/**
 * Built-in provider plugin registering Antigravity's sanctioned transports into
 * [AiProviderRegistry] and [ModelCatalog]:
 * - `"antigravity"` (Connect HTTP+JSON via `ANTIGRAVITY_LS_ADDRESS` + `ANTIGRAVITY_CSRF_TOKEN`)
 * - `"antigravity-cli"` (`agy` CLI via `node:child_process`)
 * - `"antigravity-python"` (official Python SDK via `node:child_process`)
 */
object AntigravityAiProviderPlugin {
    private val logger = NullLogger("aitooling", "antigravity")

    val antigravityFallbackModels: List<ModelInfo> = listOf(
        ModelInfo(
            id = "antigravity-gemini-3-pro",
            name = "Antigravity Gemini 3 Pro",
            contextWindow = 1000000,
            maxOutputTokens = 65536,
            thinking = ModelThinkingConfig(
                parameterName = "reasoningEffort",
                supportedValues = listOf("low", "medium", "high"),
                default = "medium"
            ),
            description = "Default Antigravity workspace model routed via sanctioned Connect service."
        ),
        ModelInfo(
            id = "antigravity-claude-4-sonnet",
            name = "Antigravity Claude 4 Sonnet",
            contextWindow = 200000,
            maxOutputTokens = 32768,
            thinking = ModelThinkingConfig(
                parameterName = "reasoningEffort",
                supportedValues = listOf("low", "medium", "high"),
                default = "medium"
            ),
            description = "Anthropic workspace model available inside Antigravity."
        )
    )

    val connectAdapter: CustomAiServiceAdapter = object : CustomAiServiceAdapter {
        override val providerId: String = "antigravity"
        override val displayName: String = "Antigravity (Connect)"
        override val defaultModel: String = AntigravityProvider.DEFAULT_MODEL
        override val defaultBaseUrl: String = ""
        override val requiresApiKey: Boolean = false
        override val supportsBaseUrl: Boolean = true
        override val fallbackModels: List<ModelInfo> = antigravityFallbackModels

        override fun resolveBaseUrl(config: MultiProviderClientConfig): String =
            config.extra["antigravityLsAddress"]?.asString().orEmpty()

        override fun resolveApiKey(config: MultiProviderClientConfig): String =
            config.extra["antigravityCsrfToken"]?.asString().orEmpty()

        override fun resolveModelName(config: MultiProviderClientConfig): String =
            config.extra["antigravityModel"]?.asString() ?: config.aiModel ?: defaultModel

        override fun createProvider(config: AppConfig, fetchModule: KNodeFetchModule): BaseAIProvider =
            AntigravityProvider(
                providerId = providerId,
                model = config.extra["antigravityModel"]?.asString() ?: defaultModel,
                customPricing = config.customPricing,
                serviceBridge = AntigravityConversationServiceBridge(
                    address = config.extra["antigravityLsAddress"]?.asString(),
                    csrfToken = config.extra["antigravityCsrfToken"]?.asString(),
                    fetchModule = fetchModule
                )
            )

        override suspend fun streamToolChatCompletion(
            payload: AiStreamRequestPayload,
            config: MultiProviderClientConfig,
            onEvent: suspend (AiStreamEvent) -> Unit,
            signal: KNodeAbortSignal?,
            fetchModule: KNodeFetchModule
        ): Boolean {
            if (signal?.aborted == true) return true
            val bridge = AntigravityConversationServiceBridge(
                address = config.extra["antigravityLsAddress"]?.asString(),
                csrfToken = config.extra["antigravityCsrfToken"]?.asString(),
                fetchModule = fetchModule
            )
            try {
                val history = payload.messages.dropLast(1).map { ChatHistoryItem(type = it.role, text = it.content.orEmpty()) }
                val userPrompt = payload.messages.lastOrNull()?.content.orEmpty()
                val res = bridge.sendMessage(
                    model = payload.model.ifBlank { defaultModel },
                    history = history,
                    userPrompt = userPrompt,
                    conversationId = config.extra["antigravityConversationId"]?.asString(),
                    reasoningEffort = payload.reasoningEffort,
                    signal = signal
                )
                if (res.text.isNotEmpty()) onEvent(AiStreamEvent.Delta(content = res.text))
                onEvent(AiStreamEvent.Done)
            } catch (err: Throwable) {
                if (err is CancellationException || err is Error) throw err
                if (signal?.aborted != true) {
                    onEvent(AiStreamEvent.Error(err.message ?: "Antigravity Connect error"))
                }
            }
            return true
        }
    }

    val cliAdapter: CustomAiServiceAdapter = object : CustomAiServiceAdapter {
        override val providerId: String = "antigravity-cli"
        override val displayName: String = "Antigravity CLI (agy)"
        override val defaultModel: String = AntigravityProvider.DEFAULT_MODEL
        override val defaultBaseUrl: String = ""
        override val requiresApiKey: Boolean = false
        override val supportsBaseUrl: Boolean = false
        override val fallbackModels: List<ModelInfo> = antigravityFallbackModels

        override fun resolveBaseUrl(config: MultiProviderClientConfig): String = ""

        override fun resolveApiKey(config: MultiProviderClientConfig): String = ""

        override fun resolveModelName(config: MultiProviderClientConfig): String =
            config.extra["antigravityModel"]?.asString() ?: config.aiModel ?: defaultModel

        override fun createProvider(config: AppConfig, fetchModule: KNodeFetchModule): BaseAIProvider =
            AntigravityProvider(
                providerId = providerId,
                model = config.extra["antigravityModel"]?.asString() ?: defaultModel,
                customPricing = config.customPricing,
                cliBridge = AntigravityCliBridge(
                    cliExecutable = config.extra["antigravityCliPath"]?.asString()
                )
            )

        override suspend fun streamToolChatCompletion(
            payload: AiStreamRequestPayload,
            config: MultiProviderClientConfig,
            onEvent: suspend (AiStreamEvent) -> Unit,
            signal: KNodeAbortSignal?,
            fetchModule: KNodeFetchModule
        ): Boolean {
            if (signal?.aborted == true) return true
            val bridge = AntigravityCliBridge(
                cliExecutable = config.extra["antigravityCliPath"]?.asString()
            )
            try {
                val history = payload.messages.dropLast(1).map { ChatHistoryItem(type = it.role, text = it.content.orEmpty()) }
                val userPrompt = payload.messages.lastOrNull()?.content.orEmpty()
                bridge.streamChat(
                    model = payload.model.ifBlank { defaultModel },
                    history = history,
                    userPrompt = userPrompt,
                    onEvent = onEvent,
                    signal = signal,
                    reasoningEffort = payload.reasoningEffort
                )
            } catch (err: Throwable) {
                if (err is CancellationException || err is Error) throw err
                if (signal?.aborted != true) {
                    onEvent(AiStreamEvent.Error(err.message ?: "Antigravity CLI error"))
                }
            }
            return true
        }
    }

    val pythonAdapter: CustomAiServiceAdapter = object : CustomAiServiceAdapter {
        override val providerId: String = "antigravity-python"
        override val displayName: String = "Antigravity Python SDK"
        override val defaultModel: String = AntigravityProvider.DEFAULT_MODEL
        override val defaultBaseUrl: String = ""
        override val requiresApiKey: Boolean = false
        override val supportsBaseUrl: Boolean = false
        override val fallbackModels: List<ModelInfo> = antigravityFallbackModels

        override fun resolveBaseUrl(config: MultiProviderClientConfig): String = ""

        override fun resolveApiKey(config: MultiProviderClientConfig): String = ""

        override fun resolveModelName(config: MultiProviderClientConfig): String =
            config.extra["antigravityModel"]?.asString() ?: config.aiModel ?: defaultModel

        override fun createProvider(config: AppConfig, fetchModule: KNodeFetchModule): BaseAIProvider =
            AntigravityProvider(
                providerId = providerId,
                model = config.extra["antigravityModel"]?.asString() ?: defaultModel,
                customPricing = config.customPricing,
                pythonBridge = AntigravityPythonSdkBridge(
                    pythonExecutable = config.extra["antigravityPythonPath"]?.asString()
                )
            )

        override suspend fun streamToolChatCompletion(
            payload: AiStreamRequestPayload,
            config: MultiProviderClientConfig,
            onEvent: suspend (AiStreamEvent) -> Unit,
            signal: KNodeAbortSignal?,
            fetchModule: KNodeFetchModule
        ): Boolean {
            if (signal?.aborted == true) return true
            val bridge = AntigravityPythonSdkBridge(
                pythonExecutable = config.extra["antigravityPythonPath"]?.asString()
            )
            try {
                bridge.streamChat(
                    model = payload.model.ifBlank { defaultModel },
                    messages = payload.messages,
                    onEvent = onEvent,
                    signal = signal,
                    reasoningEffort = payload.reasoningEffort
                )
            } catch (err: Throwable) {
                if (err is CancellationException || err is Error) throw err
                if (signal?.aborted != true) {
                    onEvent(AiStreamEvent.Error(err.message ?: "Antigravity Python SDK error"))
                }
            }
            return true
        }
    }

    fun register() {
        AiProviderRegistry.register(connectAdapter)
        AiProviderRegistry.register(cliAdapter)
        AiProviderRegistry.register(pythonAdapter)
        ModelCatalog.registerModels("antigravity", antigravityFallbackModels)
        ModelCatalog.registerModels("antigravity-cli", antigravityFallbackModels)
        ModelCatalog.registerModels("antigravity-python", antigravityFallbackModels)
        logger.debug("Registered AntigravityAiProviderPlugin (antigravity, antigravity-cli, antigravity-python)")
    }
}
