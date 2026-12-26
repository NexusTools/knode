package com.nexustools.knode.aitooling.openai

import com.nexustools.knode.aitooling.catalog.ModelCatalog
import com.nexustools.knode.aitooling.catalog.ModelInfo
import com.nexustools.knode.aitooling.catalog.ModelThinkingConfig
import com.nexustools.knode.aitooling.config.AppConfig
import com.nexustools.knode.aitooling.internal.KNodeModuleAccess
import com.nexustools.knode.aitooling.providers.AiProviderRegistry
import com.nexustools.knode.aitooling.providers.AiStreamEvent
import com.nexustools.knode.aitooling.providers.AiStreamRequestPayload
import com.nexustools.knode.aitooling.providers.BaseAIProvider
import com.nexustools.knode.aitooling.providers.CustomAiServiceAdapter
import com.nexustools.knode.aitooling.providers.CustomOpenAIProvider
import com.nexustools.knode.aitooling.providers.MultiProviderClientConfig
import com.nexustools.knode.aitooling.providers.OpenAIProvider
import com.nexustools.knode.aitooling.providers.OpenAiWire
import com.nexustools.knode.aitooling.providers.SseLineReader
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.nulllogger.NullLogger
import kotlinx.coroutines.CancellationException

/**
 * Built-in provider plugin registering `"openai"` and `"custom-openai"` adapters and catalog entries
 * into [AiProviderRegistry] and [ModelCatalog].
 */
object OpenAiProviderPlugin {
    private val logger = NullLogger("aitooling", "openai")

    val openAiFallbackModels: List<ModelInfo> = listOf(
        ModelInfo(
            id = "gpt-6-astra",
            name = "GPT-6 Astra (1.05M Context | $10.00/$50.00 MTok)",
            contextWindow = 1050000,
            maxOutputTokens = 128000,
            inputCostPer1M = 10.00,
            outputCostPer1M = 50.00,
            thinking = ModelThinkingConfig(
                parameterName = "reasoning.effort",
                supportedValues = listOf("low", "medium", "high", "xhigh", "max"),
                default = "medium"
            ),
            description = "Ultra-high intelligence frontier model."
        ),
        ModelInfo(
            id = "gpt-6.1-sol",
            name = "GPT-6.1 Sol (1.05M Context | $2.00/$10.00 MTok)",
            contextWindow = 1050000,
            maxOutputTokens = 128000,
            inputCostPer1M = 2.00,
            outputCostPer1M = 10.00,
            thinking = ModelThinkingConfig(
                parameterName = "reasoning.effort",
                supportedValues = listOf("low", "medium", "high", "xhigh", "max"),
                default = "medium"
            ),
            description = "Balanced frontier reasoning and execution model."
        ),
        ModelInfo(
            id = "gpt-6-luna",
            name = "GPT-6 Luna (1.05M Context | $0.10/$0.50 MTok)",
            contextWindow = 1050000,
            maxOutputTokens = 128000,
            inputCostPer1M = 0.10,
            outputCostPer1M = 0.50,
            thinking = ModelThinkingConfig(
                parameterName = "reasoning.effort",
                supportedValues = listOf("none", "low", "medium", "high", "xhigh", "max"),
                default = "none"
            ),
            description = "High-speed, low-cost frontier model."
        ),
        ModelInfo(
            id = "gpt-4o",
            name = "GPT-4o (128k Context | $2.50/$10.00 MTok)",
            contextWindow = 128000,
            maxOutputTokens = 16384,
            inputCostPer1M = 2.50,
            outputCostPer1M = 10.00,
            description = "Multimodal flagship model."
        ),
        ModelInfo(
            id = "gpt-4o-mini",
            name = "GPT-4o Mini (128k Context | $0.15/$0.60 MTok)",
            contextWindow = 128000,
            maxOutputTokens = 16384,
            inputCostPer1M = 0.15,
            outputCostPer1M = 0.60,
            description = "Fast, economical multimodal model."
        ),
        ModelInfo(
            id = "o3-mini",
            name = "o3-mini (200k Context | $1.10/$4.40 MTok)",
            contextWindow = 200000,
            maxOutputTokens = 100000,
            inputCostPer1M = 1.10,
            outputCostPer1M = 4.40,
            thinking = ModelThinkingConfig(
                parameterName = "reasoning.effort",
                supportedValues = listOf("low", "medium", "high"),
                default = "medium"
            ),
            description = "Reasoning model for math, coding, and science."
        ),
        ModelInfo(
            id = "o1",
            name = "o1 (200k Context | $15.00/$60.00 MTok)",
            contextWindow = 200000,
            maxOutputTokens = 100000,
            inputCostPer1M = 15.00,
            outputCostPer1M = 60.00,
            thinking = ModelThinkingConfig(
                parameterName = "reasoning.effort",
                supportedValues = listOf("low", "medium", "high"),
                default = "medium"
            ),
            description = "Deep reasoning model for high complexity."
        )
    )

    val customOpenAiFallbackModels: List<ModelInfo> = listOf(
        ModelInfo(
            id = "local-model",
            name = "Local Model (LM Studio / Ollama / LocalAI)",
            contextWindow = 32768,
            inputCostPer1M = 0.00,
            outputCostPer1M = 0.00,
            description = "Locally running OpenAI-compatible model."
        )
    )

    val openAiAdapter: CustomAiServiceAdapter = object : CustomAiServiceAdapter {
        override val providerId: String = "openai"
        override val displayName: String = "OpenAI"
        override val defaultModel: String = "gpt-4o"
        override val defaultBaseUrl: String = "https://api.openai.com"
        override val requiresApiKey: Boolean = true
        override val supportsBaseUrl: Boolean = false
        override val fallbackModels: List<ModelInfo> = openAiFallbackModels

        override fun resolveBaseUrl(config: MultiProviderClientConfig): String = defaultBaseUrl

        override fun resolveApiKey(config: MultiProviderClientConfig): String = config.openaiApiKey.orEmpty()

        override fun resolveModelName(config: MultiProviderClientConfig): String =
            config.openaiModel ?: config.aiModel ?: defaultModel

        override fun createProvider(config: AppConfig, fetchModule: KNodeFetchModule): BaseAIProvider =
            OpenAIProvider(
                apiKey = config.openai.apiKey,
                model = config.openai.model,
                customPricing = config.customPricing,
                fetchModule = fetchModule
            )

        override suspend fun fetchModels(
            apiKey: String?,
            baseUrl: String?,
            config: MultiProviderClientConfig?,
            fetchModule: KNodeFetchModule
        ): List<ModelInfo> {
            val key = apiKey ?: config?.openaiApiKey
            if (key.isNullOrBlank()) return openAiFallbackModels
            val cleanBase = (baseUrl ?: "https://api.openai.com/v1").trim().trimEnd('/')
            val modelsUrl = if (cleanBase.endsWith("/v1")) "$cleanBase/models" else "$cleanBase/v1/models"
            val res = fetchModule.fetch(
                modelsUrl,
                KNodeFetchRequestInit(
                    method = "GET",
                    headers = mapOf(
                        "Authorization" to "Bearer $key",
                        "Accept" to "application/json"
                    )
                )
            ).await()
            if (!res.ok) {
                logger.warn("Failed to dynamically fetch OpenAI models: HTTP ${res.status}")
                return openAiFallbackModels
            }
            val data = BinaryObjectCodec.jsonToValue(res.text().await())
            val fetchedMap = LinkedHashMap<String, ModelInfo>()
            for (item in openAiFallbackModels) fetchedMap[item.id] = item
            for (m in data["data"]?.arrayElements.orEmpty()) {
                val id = m["id"]?.asString().orEmpty()
                if (id.startsWith("gpt-") || id.startsWith("o1") || id.startsWith("o3") || id.startsWith("o4")) {
                    if (!fetchedMap.containsKey(id)) {
                        val isThinking = id.startsWith("o") || "sol" in id || "astra" in id
                        fetchedMap[id] = ModelInfo(
                            id = id,
                            name = "$id (Discovered)",
                            contextWindow = 1050000,
                            inputCostPer1M = 2.00,
                            outputCostPer1M = 10.00,
                            thinking = if (isThinking) {
                                ModelThinkingConfig(
                                    parameterName = "reasoning.effort",
                                    supportedValues = listOf("low", "medium", "high", "xhigh"),
                                    default = "medium"
                                )
                            } else null
                        )
                    }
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
            streamOpenAiEndpoint(
                payload = payload,
                baseUrl = resolveBaseUrl(config),
                apiKey = resolveApiKey(config),
                providerLabel = displayName,
                onEvent = onEvent,
                signal = signal,
                fetchModule = fetchModule
            )
            return true
        }
    }

    val customOpenAiAdapter: CustomAiServiceAdapter = object : CustomAiServiceAdapter {
        override val providerId: String = "custom-openai"
        override val displayName: String = "Custom OpenAI"
        override val defaultModel: String = "local-model"
        override val defaultBaseUrl: String = "http://localhost:1234"
        override val requiresApiKey: Boolean = false
        override val supportsBaseUrl: Boolean = true
        override val fallbackModels: List<ModelInfo> = customOpenAiFallbackModels

        override fun resolveBaseUrl(config: MultiProviderClientConfig): String =
            (config.customOpenAiBaseUrl ?: config.lmStudioUrl ?: defaultBaseUrl)
                .replace(TRAILING_V1_REGEX, "")
                .trimEnd('/')

        override fun resolveApiKey(config: MultiProviderClientConfig): String =
            config.customOpenAiApiKey.orEmpty()

        override fun resolveModelName(config: MultiProviderClientConfig): String =
            config.customOpenAiModel ?: config.aiModel ?: defaultModel

        override fun createProvider(config: AppConfig, fetchModule: KNodeFetchModule): BaseAIProvider {
            val target = config.customOpenAITargets.firstOrNull { it.id == config.customOpenAI.activeTargetId }
                ?: config.customOpenAITargets.firstOrNull()
            return CustomOpenAIProvider(
                baseUrl = target?.baseUrl.orEmpty(),
                apiKey = target?.apiKey.orEmpty(),
                model = target?.model.orEmpty(),
                customPricing = config.customPricing,
                fetchModule = fetchModule
            )
        }

        override suspend fun fetchModels(
            apiKey: String?,
            baseUrl: String?,
            config: MultiProviderClientConfig?,
            fetchModule: KNodeFetchModule
        ): List<ModelInfo> {
            val rawUrl = (baseUrl ?: config?.customOpenAiBaseUrl ?: "").trim().trimEnd('/')
            if (rawUrl.isEmpty()) return emptyList()
            val cleanUrl = if (rawUrl.endsWith("/v1")) rawUrl else "$rawUrl/v1"
            val headers = linkedMapOf("Accept" to "application/json")
            val key = apiKey ?: config?.customOpenAiApiKey
            if (!key.isNullOrBlank()) {
                headers["Authorization"] = "Bearer $key"
            }
            val res = fetchModule.fetch("$cleanUrl/models", KNodeFetchRequestInit(method = "GET", headers = headers)).await()
            if (!res.ok) {
                logger.warn("Failed to dynamically fetch custom-openai models: HTTP ${res.status}")
                return emptyList()
            }
            val data = BinaryObjectCodec.jsonToValue(res.text().await())
            val arr = data["data"]?.arrayElements.orEmpty()
            return arr.mapNotNull { m ->
                val id = m["id"]?.asString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val ctxWin = m["context_length"]?.let { if (it.isNull) null else it.asInt() }
                    ?: m["contextWindow"]?.let { if (it.isNull) null else it.asInt() }
                    ?: 16384
                ModelInfo(
                    id = id,
                    name = "$id (Local Endpoint)",
                    contextWindow = ctxWin,
                    inputCostPer1M = 0.0,
                    outputCostPer1M = 0.0,
                    parameters = m["params"]?.asString(),
                    description = m["description"]?.asString()
                )
            }
        }

        override suspend fun streamToolChatCompletion(
            payload: AiStreamRequestPayload,
            config: MultiProviderClientConfig,
            onEvent: suspend (AiStreamEvent) -> Unit,
            signal: KNodeAbortSignal?,
            fetchModule: KNodeFetchModule
        ): Boolean {
            streamOpenAiEndpoint(
                payload = payload,
                baseUrl = resolveBaseUrl(config),
                apiKey = resolveApiKey(config),
                providerLabel = displayName,
                onEvent = onEvent,
                signal = signal,
                fetchModule = fetchModule
            )
            return true
        }
    }

    fun register() {
        AiProviderRegistry.register(openAiAdapter)
        AiProviderRegistry.register(customOpenAiAdapter)
        ModelCatalog.registerModels("openai", openAiFallbackModels)
        ModelCatalog.registerModels("custom-openai", customOpenAiFallbackModels)
        logger.debug("Registered OpenAiProviderPlugin (openai, custom-openai)")
    }

    private suspend fun streamOpenAiEndpoint(
        payload: AiStreamRequestPayload,
        baseUrl: String,
        apiKey: String,
        providerLabel: String,
        onEvent: suspend (AiStreamEvent) -> Unit,
        signal: KNodeAbortSignal?,
        fetchModule: KNodeFetchModule
    ) {
        val cleanBase = baseUrl.trimEnd('/')
        val endpoint = if (cleanBase.endsWith("/v1")) "$cleanBase/chat/completions" else "$cleanBase/v1/chat/completions"
        try {
            if (signal?.aborted == true) return
            val headers = linkedMapOf(
                "Content-Type" to "application/json",
                "Accept" to "text/event-stream"
            )
            if (apiKey.isNotBlank()) {
                headers["Authorization"] = "Bearer $apiKey"
            }
            val bodyJson = OpenAiWire.buildStreamRequestJson(payload)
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
                onEvent(AiStreamEvent.Error("$providerLabel returned HTTP ${response.status}$suffix"))
                return
            }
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
                    OpenAiWire.parseSseJson(dataStr)
                } catch (err: Throwable) {
                    if (err is CancellationException || err is Error) throw err
                    sentDone = true
                    onEvent(AiStreamEvent.Error("Malformed SSE JSON from $providerLabel: ${err.message}"))
                    return@streamLines false
                }
                if (parsed.errorMessage != null) {
                    sentDone = true
                    onEvent(AiStreamEvent.Error("$providerLabel error: ${parsed.errorMessage}"))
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
                onEvent(AiStreamEvent.Error("Cannot connect to $providerLabel at $baseUrl (${err.message})."))
            }
        }
    }

    private val TRAILING_V1_REGEX = Regex("/v1/?$")
}
