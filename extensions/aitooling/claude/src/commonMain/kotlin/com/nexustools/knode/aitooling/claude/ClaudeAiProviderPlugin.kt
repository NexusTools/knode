package com.nexustools.knode.aitooling.claude

import com.nexustools.knode.aitooling.catalog.ModelCatalog
import com.nexustools.knode.aitooling.catalog.ModelInfo
import com.nexustools.knode.aitooling.catalog.ModelThinkingConfig
import com.nexustools.knode.aitooling.config.AppConfig
import com.nexustools.knode.aitooling.internal.PlatformAiTooling
import com.nexustools.knode.aitooling.providers.AiProviderRegistry
import com.nexustools.knode.aitooling.providers.AiStreamEvent
import com.nexustools.knode.aitooling.providers.AiStreamRequestPayload
import com.nexustools.knode.aitooling.providers.AnthropicWire
import com.nexustools.knode.aitooling.providers.BaseAIProvider
import com.nexustools.knode.aitooling.providers.ClaudeProvider
import com.nexustools.knode.aitooling.providers.CustomAiServiceAdapter
import com.nexustools.knode.aitooling.providers.CustomClaudeProvider
import com.nexustools.knode.aitooling.providers.MultiProviderClientConfig
import com.nexustools.knode.aitooling.providers.SseLineReader
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.nulllogger.NullLogger
import kotlinx.coroutines.CancellationException

/**
 * Built-in provider plugin registering `"claude"` and `"custom-claude"` adapters and catalog
 * entries into [AiProviderRegistry] and [ModelCatalog].
 */
object ClaudeAiProviderPlugin {
    private val logger = NullLogger("aitooling", "claude")

    val claudeFallbackModels: List<ModelInfo> = listOf(
        ModelInfo(
            id = "claude-opus-4-8",
            name = "Claude Opus 4.8 (200k Context | $15.00/$75.00 MTok)",
            contextWindow = 200000,
            maxOutputTokens = 128000,
            inputCostPer1M = 15.00,
            outputCostPer1M = 75.00,
            thinking = ModelThinkingConfig(
                parameterName = "thinking.type",
                supportedValues = listOf("adaptive", "low", "medium", "high"),
                default = "adaptive"
            ),
            description = "Deep analytical and research reasoning model."
        ),
        ModelInfo(
            id = "claude-sonnet-5",
            name = "Claude Sonnet 5 (200k Context | $3.00/$15.00 MTok)",
            contextWindow = 200000,
            maxOutputTokens = 128000,
            inputCostPer1M = 3.00,
            outputCostPer1M = 15.00,
            thinking = ModelThinkingConfig(
                parameterName = "thinking.type",
                supportedValues = listOf("adaptive", "low", "medium", "high"),
                default = "adaptive"
            ),
            description = "Next-gen flagship software engineering model."
        ),
        ModelInfo(
            id = "claude-haiku-5-5",
            name = "Claude Haiku 5.5 (1M Context | $0.10/$0.50 MTok)",
            contextWindow = 1000000,
            maxOutputTokens = 128000,
            inputCostPer1M = 0.10,
            outputCostPer1M = 0.50,
            thinking = ModelThinkingConfig(
                parameterName = "thinking.type",
                supportedValues = listOf("adaptive", "low", "medium", "high"),
                default = "adaptive"
            ),
            description = "Ultra-fast 1M context model with adaptive thinking."
        ),
        ModelInfo(
            id = "claude-3-7-sonnet-latest",
            name = "Claude 3.7 Sonnet (200k Context | $3.00/$15.00 MTok)",
            contextWindow = 200000,
            maxOutputTokens = 128000,
            inputCostPer1M = 3.00,
            outputCostPer1M = 15.00,
            thinking = ModelThinkingConfig(
                parameterName = "thinking.type",
                supportedValues = listOf("adaptive", "low", "medium", "high"),
                default = "adaptive"
            ),
            description = "Hybrid reasoning model with extended thinking budget."
        ),
        ModelInfo(
            id = "claude-3-5-sonnet-20241022",
            name = "Claude 3.5 Sonnet (200k Context | $3.00/$15.00 MTok)",
            contextWindow = 200000,
            maxOutputTokens = 8192,
            inputCostPer1M = 3.00,
            outputCostPer1M = 15.00,
            description = "Industry standard for coding and general tasks."
        )
    )

    val customClaudeFallbackModels: List<ModelInfo> = listOf(
        ModelInfo(
            id = "custom-claude",
            name = "Custom Claude Model",
            contextWindow = 100000,
            inputCostPer1M = 0.00,
            outputCostPer1M = 0.00,
            description = "Custom Anthropic-compatible target."
        )
    )

    val claudeAdapter: CustomAiServiceAdapter = object : CustomAiServiceAdapter {
        override val providerId: String = "claude"
        override val displayName: String = "Anthropic Claude"
        override val defaultModel: String = "claude-3-5-sonnet-20241022"
        override val defaultBaseUrl: String = ClaudeProvider.DEFAULT_BASE_URL
        override val requiresApiKey: Boolean = true
        override val supportsBaseUrl: Boolean = false
        override val fallbackModels: List<ModelInfo> = claudeFallbackModels

        override fun resolveBaseUrl(config: MultiProviderClientConfig): String = defaultBaseUrl

        override fun resolveApiKey(config: MultiProviderClientConfig): String = config.claudeApiKey.orEmpty()

        override fun resolveModelName(config: MultiProviderClientConfig): String =
            config.claudeModel ?: config.aiModel ?: defaultModel

        override fun createProvider(config: AppConfig, fetchModule: KNodeFetchModule): BaseAIProvider =
            ClaudeProvider(
                apiKey = config.claude.apiKey,
                model = config.claude.model,
                customPricing = config.customPricing,
                fetchModule = fetchModule
            )

        override suspend fun fetchModels(
            apiKey: String?,
            baseUrl: String?,
            config: MultiProviderClientConfig?,
            fetchModule: KNodeFetchModule
        ): List<ModelInfo> {
            val key = apiKey ?: config?.claudeApiKey
            if (key.isNullOrBlank()) return claudeFallbackModels
            val cleanBase = (baseUrl ?: defaultBaseUrl).trim().trimEnd('/')
            val endpoint = if (cleanBase.endsWith("/v1")) "$cleanBase/models" else "$cleanBase/v1/models"
            val headers = linkedMapOf(
                "x-api-key" to key,
                "anthropic-version" to "2023-06-01",
                "Accept" to "application/json"
            )
            if (PlatformAiTooling.isBrowserEnvironment()) {
                headers["anthropic-dangerous-direct-browser-access"] = "true"
            }
            val res = fetchModule.fetch(endpoint, KNodeFetchRequestInit(method = "GET", headers = headers)).await()
            if (!res.ok) {
                logger.warn("Failed to dynamically fetch Claude models: HTTP ${res.status}")
                return claudeFallbackModels
            }
            val data = BinaryObjectCodec.jsonToValue(res.text().await())
            val arr = data["data"]?.arrayElements.orEmpty()
            if (arr.isEmpty()) return claudeFallbackModels
            val fetchedMap = LinkedHashMap<String, ModelInfo>()
            for (item in claudeFallbackModels) fetchedMap[item.id] = item
            for (m in arr) {
                val id = m["id"]?.asString().orEmpty()
                if (id.isNotBlank() && !fetchedMap.containsKey(id)) {
                    val displayName = m["display_name"]?.asString()?.takeIf { it.isNotBlank() } ?: id
                    fetchedMap[id] = ModelInfo(
                        id = id,
                        name = displayName,
                        contextWindow = 200000,
                        inputCostPer1M = 3.00,
                        outputCostPer1M = 15.00,
                        thinking = if ("3-7" in id || "5" in id) {
                            ModelThinkingConfig(
                                parameterName = "thinking.type",
                                supportedValues = listOf("adaptive", "low", "medium", "high"),
                                default = "adaptive"
                            )
                        } else null
                    )
                }
            }
            return fetchedMap.values.toList()
        }

        override suspend fun streamToolChatCompletion(
            payload: AiStreamRequestPayload,
            config: MultiProviderClientConfig,
            onEvent: suspend (AiStreamEvent) -> Unit,
            signal: KNodeAbortSignal?,
            fetchModule: KNodeFetchModule
        ): Boolean {
            streamClaudeEndpoint(
                payload = payload,
                baseUrl = resolveBaseUrl(config),
                apiKey = resolveApiKey(config),
                onEvent = onEvent,
                signal = signal,
                fetchModule = fetchModule
            )
            return true
        }
    }

    val customClaudeAdapter: CustomAiServiceAdapter = object : CustomAiServiceAdapter {
        override val providerId: String = "custom-claude"
        override val displayName: String = "Custom Claude"
        override val defaultModel: String = "custom-claude"
        override val defaultBaseUrl: String = "http://localhost:8080"
        override val requiresApiKey: Boolean = false
        override val supportsBaseUrl: Boolean = true
        override val fallbackModels: List<ModelInfo> = customClaudeFallbackModels

        override fun resolveBaseUrl(config: MultiProviderClientConfig): String =
            (config.customClaudeBaseUrl ?: defaultBaseUrl).trimEnd('/')

        override fun resolveApiKey(config: MultiProviderClientConfig): String =
            config.customClaudeApiKey.orEmpty()

        override fun resolveModelName(config: MultiProviderClientConfig): String =
            config.customClaudeModel ?: config.aiModel ?: defaultModel

        override fun createProvider(config: AppConfig, fetchModule: KNodeFetchModule): BaseAIProvider {
            val target = config.customClaudeTargets.firstOrNull { it.id == config.customClaude.activeTargetId }
                ?: config.customClaudeTargets.firstOrNull()
            return CustomClaudeProvider(
                baseUrl = target?.baseUrl.orEmpty(),
                apiKey = target?.apiKey.orEmpty(),
                model = target?.model.orEmpty(),
                customPricing = config.customPricing,
                fetchModule = fetchModule
            )
        }

        override suspend fun streamToolChatCompletion(
            payload: AiStreamRequestPayload,
            config: MultiProviderClientConfig,
            onEvent: suspend (AiStreamEvent) -> Unit,
            signal: KNodeAbortSignal?,
            fetchModule: KNodeFetchModule
        ): Boolean {
            streamClaudeEndpoint(
                payload = payload,
                baseUrl = resolveBaseUrl(config),
                apiKey = resolveApiKey(config),
                onEvent = onEvent,
                signal = signal,
                fetchModule = fetchModule
            )
            return true
        }
    }

    fun register() {
        AiProviderRegistry.register(claudeAdapter)
        AiProviderRegistry.register(customClaudeAdapter)
        ModelCatalog.registerModels("claude", claudeFallbackModels)
        ModelCatalog.registerModels("custom-claude", customClaudeFallbackModels)
        logger.debug("Registered ClaudeAiProviderPlugin (claude, custom-claude)")
    }

    private suspend fun streamClaudeEndpoint(
        payload: AiStreamRequestPayload,
        baseUrl: String,
        apiKey: String,
        onEvent: suspend (AiStreamEvent) -> Unit,
        signal: KNodeAbortSignal?,
        fetchModule: KNodeFetchModule
    ) {
        val cleanBase = baseUrl.trimEnd('/')
        val endpoint = if (cleanBase.endsWith("/v1")) "$cleanBase/messages" else "$cleanBase/v1/messages"
        if (apiKey.isBlank() && cleanBase == ClaudeProvider.DEFAULT_BASE_URL) {
            onEvent(
                AiStreamEvent.Error(
                    "Anthropic Claude API Key is not configured. Open AI Settings to set your Claude API key."
                )
            )
            return
        }
        try {
            if (signal?.aborted == true) return
            val headers = AnthropicWire.buildHeaders(apiKey, streaming = true)
            val bodyJson = AnthropicWire.buildStreamRequestJson(payload)
            val response = fetchModule.fetch(
                endpoint,
                KNodeFetchRequestInit(
                    method = "POST",
                    headers = headers,
                    body = KNodeBuffer.from(bodyJson),
                    signal = signal
                )
            ).await()
            if (!response.ok) {
                val errBody = SseLineReader.readErrorBody(response)
                val suffix = if (errBody.isNotEmpty()) ": ${errBody.take(160)}" else ""
                onEvent(AiStreamEvent.Error("Claude HTTP ${response.status}$suffix"))
                return
            }
            var toolIndex = -1
            var sentDone = false
            SseLineReader.streamLines(response, signal) { rawLine ->
                val trimmed = rawLine.trim()
                if (trimmed.isEmpty() || trimmed.startsWith(":") || !trimmed.startsWith("data:")) {
                    return@streamLines true
                }
                val dataStr = trimmed.removePrefix("data:").trim()
                if (dataStr == "[DONE]") {
                    sentDone = true
                    onEvent(AiStreamEvent.Done)
                    return@streamLines false
                }
                if (dataStr.isEmpty()) return@streamLines true
                val parsed = try {
                    AnthropicWire.parseSseJson(dataStr, toolIndex)
                } catch (err: Throwable) {
                    if (err is CancellationException || err is Error) throw err
                    sentDone = true
                    onEvent(AiStreamEvent.Error("Malformed Claude SSE JSON: ${err.message}"))
                    return@streamLines false
                }
                toolIndex = parsed.nextToolCallIndex
                if (parsed.errorMessage != null) {
                    sentDone = true
                    onEvent(AiStreamEvent.Error("Claude error: ${parsed.errorMessage}"))
                    return@streamLines false
                }
                parsed.event?.let { onEvent(it) }
                true
            }
            if (!sentDone && signal?.aborted != true) {
                onEvent(AiStreamEvent.Done)
            }
        } catch (err: Throwable) {
            if (err is CancellationException || err is Error) throw err
            if (signal?.aborted != true) {
                onEvent(AiStreamEvent.Error("Claude error: ${err.message}"))
            }
        }
    }
}
