package com.nexustools.knode.aitooling.gemini

import com.nexustools.knode.aitooling.catalog.ModelCatalog
import com.nexustools.knode.aitooling.catalog.ModelInfo
import com.nexustools.knode.aitooling.catalog.ModelThinkingConfig
import com.nexustools.knode.aitooling.config.AppConfig
import com.nexustools.knode.aitooling.providers.AiProviderRegistry
import com.nexustools.knode.aitooling.providers.AiStreamEvent
import com.nexustools.knode.aitooling.providers.AiStreamRequestPayload
import com.nexustools.knode.aitooling.providers.BaseAIProvider
import com.nexustools.knode.aitooling.providers.CustomAiServiceAdapter
import com.nexustools.knode.aitooling.providers.GeminiProvider
import com.nexustools.knode.aitooling.providers.GeminiWire
import com.nexustools.knode.aitooling.providers.MultiProviderClientConfig
import com.nexustools.knode.aitooling.providers.SseLineReader
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.modules.url.URLSearchParams
import com.nexustools.knode.nulllogger.NullLogger
import kotlinx.coroutines.CancellationException

/**
 * Built-in provider plugin registering `"gemini"` (API-key authentication only) and its model
 * catalog entries into [AiProviderRegistry] and [ModelCatalog].
 */
object GeminiAiProviderPlugin {
    private val logger = NullLogger("aitooling", "gemini")

    val geminiFallbackModels: List<ModelInfo> = listOf(
        ModelInfo(
            id = "gemini-3.8-flash",
            name = "Gemini 3.8 Flash (1.05M Context | $0.75/$3.75 MTok)",
            contextWindow = 1048576,
            maxOutputTokens = 65536,
            inputCostPer1M = 0.75,
            outputCostPer1M = 3.75,
            thinking = ModelThinkingConfig(
                parameterName = "thinkingConfig.thinkingLevel",
                supportedValues = listOf("low", "medium", "high"),
                default = "high"
            ),
            description = "Next-gen multimodal reasoning Flash model."
        ),
        ModelInfo(
            id = "gemini-3.7-flash",
            name = "Gemini 3.7 Flash (1.05M Context | $0.75/$3.75 MTok)",
            contextWindow = 1048576,
            maxOutputTokens = 65536,
            inputCostPer1M = 0.75,
            outputCostPer1M = 3.75,
            thinking = ModelThinkingConfig(
                parameterName = "thinkingConfig.thinkingLevel",
                supportedValues = listOf("low", "medium", "high"),
                default = "medium"
            ),
            description = "Multimodal Flash model with thinking level controls."
        ),
        ModelInfo(
            id = "gemini-3.6-flash",
            name = "Gemini 3.6 Flash (1.05M Context | $0.75/$3.75 MTok)",
            contextWindow = 1048576,
            maxOutputTokens = 65536,
            inputCostPer1M = 0.75,
            outputCostPer1M = 3.75,
            thinking = ModelThinkingConfig(
                parameterName = "thinkingConfig.thinkingLevel",
                supportedValues = listOf("low", "medium", "high"),
                default = "medium"
            ),
            description = "Fast reasoning Flash model."
        ),
        ModelInfo(
            id = "gemini-3.5-flash-lite",
            name = "Gemini 3.5 Flash-Lite (1.05M Context | $0.25/$1.25 MTok)",
            contextWindow = 1048576,
            maxOutputTokens = 65536,
            inputCostPer1M = 0.25,
            outputCostPer1M = 1.25,
            thinking = ModelThinkingConfig(
                parameterName = "thinkingConfig.thinkingLevel",
                supportedValues = listOf("low", "medium"),
                default = "low"
            ),
            description = "Lightweight, ultra-fast Flash model."
        ),
        ModelInfo(
            id = "gemini-2.5-flash",
            name = "Gemini 2.5 Flash (1.05M Context | $0.075/$0.30 MTok)",
            contextWindow = 1048576,
            maxOutputTokens = 65536,
            inputCostPer1M = 0.075,
            outputCostPer1M = 0.30,
            description = "1M Context high-speed model."
        ),
        ModelInfo(
            id = "gemini-2.5-pro",
            name = "Gemini 2.5 Pro (2.1M Context | $1.25/$5.00 MTok)",
            contextWindow = 2097152,
            maxOutputTokens = 65536,
            inputCostPer1M = 1.25,
            outputCostPer1M = 5.00,
            thinking = ModelThinkingConfig(
                parameterName = "thinkingConfig.thinkingLevel",
                supportedValues = listOf("low", "medium", "high"),
                default = "high"
            ),
            description = "2M Context reasoning model."
        )
    )

    val geminiAdapter: CustomAiServiceAdapter = object : CustomAiServiceAdapter {
        override val providerId: String = "gemini"
        override val displayName: String = "Google Gemini"
        override val defaultModel: String = "gemini-2.5-flash"
        override val defaultBaseUrl: String = GeminiProvider.DEFAULT_BASE_URL
        override val requiresApiKey: Boolean = true
        override val supportsBaseUrl: Boolean = false
        override val fallbackModels: List<ModelInfo> = geminiFallbackModels

        override fun resolveBaseUrl(config: MultiProviderClientConfig): String = defaultBaseUrl

        override fun resolveApiKey(config: MultiProviderClientConfig): String = config.geminiApiKey.orEmpty()

        override fun resolveModelName(config: MultiProviderClientConfig): String =
            config.geminiModel ?: config.aiModel ?: defaultModel

        override fun createProvider(config: AppConfig, fetchModule: KNodeFetchModule): BaseAIProvider =
            GeminiProvider(
                config = config.gemini,
                customPricing = config.customPricing,
                fetchModule = fetchModule
            )

        override suspend fun fetchModels(
            apiKey: String?,
            baseUrl: String?,
            config: MultiProviderClientConfig?,
            fetchModule: KNodeFetchModule
        ): List<ModelInfo> {
            val key = apiKey ?: config?.geminiApiKey
            if (key.isNullOrBlank()) return geminiFallbackModels
            val cleanBase = (baseUrl ?: defaultBaseUrl).trim().trimEnd('/')
            val endpoint = "$cleanBase/v1beta/models?key=${URLSearchParams.encodeFormComponent(key)}"
            val res = fetchModule.fetch(
                endpoint,
                KNodeFetchRequestInit(method = "GET", headers = mapOf("Accept" to "application/json"))
            ).await()
            if (!res.ok) {
                logger.warn("Failed to dynamically fetch Gemini models: HTTP ${res.status}")
                return geminiFallbackModels
            }
            val data = BinaryObjectCodec.jsonToValue(res.text().await())
            val arr = data["models"]?.arrayElements.orEmpty()
            if (arr.isEmpty()) return geminiFallbackModels
            val fetchedMap = LinkedHashMap<String, ModelInfo>()
            for (item in geminiFallbackModels) fetchedMap[item.id] = item
            for (m in arr) {
                val rawName = m["name"]?.asString().orEmpty()
                val methods = m["supportedGenerationMethods"]?.arrayElements?.mapNotNull { it.asString() }.orEmpty()
                if (rawName.isNotBlank() && "generateContent" in methods) {
                    val id = rawName.removePrefix("models/")
                    if (!fetchedMap.containsKey(id)) {
                        val displayName = m["displayName"]?.asString()?.takeIf { it.isNotBlank() } ?: id
                        val inputLimit = m["inputTokenLimit"]?.let { if (it.isNull) null else it.asInt() } ?: 1048576
                        fetchedMap[id] = ModelInfo(
                            id = id,
                            name = displayName,
                            contextWindow = inputLimit,
                            inputCostPer1M = 0.75,
                            outputCostPer1M = 3.75,
                            thinking = if ("3." in id || "pro" in id) {
                                ModelThinkingConfig(
                                    parameterName = "thinkingConfig.thinkingLevel",
                                    supportedValues = listOf("low", "medium", "high"),
                                    default = "high"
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
            val baseUrl = resolveBaseUrl(config)
            val modelId = payload.model.substringBefore(":").ifBlank { defaultModel }
            val apiKey = resolveApiKey(config)
            if (apiKey.isBlank()) {
                onEvent(
                    AiStreamEvent.Error(
                        "Google Gemini API Key is not configured. Open AI Settings to configure Gemini."
                    )
                )
                return true
            }

            val endpoint = GeminiWire.buildEndpoint(
                baseUrl = baseUrl,
                modelId = modelId,
                streaming = true,
                apiKey = apiKey
            )
            try {
                if (signal?.aborted == true) return true
                val headers = GeminiWire.buildHeaders(streaming = true)
                val bodyJson = GeminiWire.buildStreamRequestJson(payload)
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
                    onEvent(AiStreamEvent.Error("Gemini HTTP ${response.status}: ${errBody.take(160)}"))
                    return true
                }

                var toolIndex = 0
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
                        GeminiWire.parseSseJson(dataStr, toolIndex)
                    } catch (err: Throwable) {
                        if (err is CancellationException || err is Error) throw err
                        sentDone = true
                        onEvent(AiStreamEvent.Error("Malformed Gemini SSE JSON: ${err.message}"))
                        return@streamLines false
                    }
                    toolIndex = parsed.nextToolIndex
                    if (parsed.errorMessage != null) {
                        sentDone = true
                        onEvent(AiStreamEvent.Error("Gemini error: ${parsed.errorMessage}"))
                        return@streamLines false
                    }
                    for (delta in parsed.deltas) {
                        onEvent(delta)
                    }
                    true
                }
                if (!sentDone && signal?.aborted != true) {
                    onEvent(AiStreamEvent.Done)
                }
            } catch (err: Throwable) {
                if (err is CancellationException || err is Error) throw err
                if (signal?.aborted != true) {
                    onEvent(AiStreamEvent.Error("Gemini stream error: ${err.message}"))
                }
            }
            return true
        }
    }

    fun register() {
        AiProviderRegistry.register(geminiAdapter)
        ModelCatalog.registerModels("gemini", geminiFallbackModels)
        logger.debug("Registered GeminiAiProviderPlugin (gemini)")
    }
}
