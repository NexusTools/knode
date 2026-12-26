package com.nexustools.knode.aitooling.grok

import com.nexustools.knode.aitooling.catalog.ModelCatalog
import com.nexustools.knode.aitooling.catalog.ModelInfo
import com.nexustools.knode.aitooling.catalog.ModelThinkingConfig
import com.nexustools.knode.aitooling.config.AppConfig
import com.nexustools.knode.aitooling.providers.AiProviderRegistry
import com.nexustools.knode.aitooling.providers.AiStreamEvent
import com.nexustools.knode.aitooling.providers.AiStreamRequestPayload
import com.nexustools.knode.aitooling.providers.BaseAIProvider
import com.nexustools.knode.aitooling.providers.CustomAiServiceAdapter
import com.nexustools.knode.aitooling.providers.GrokProvider
import com.nexustools.knode.aitooling.providers.MultiProviderClientConfig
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
 * Built-in provider plugin registering `"grok"` (xAI) adapter and model catalog entries into
 * [AiProviderRegistry] and [ModelCatalog].
 */
object GrokAiProviderPlugin {
    private val logger = NullLogger("aitooling", "grok")

    val grokFallbackModels: List<ModelInfo> = listOf(
        ModelInfo(
            id = "grok-4.7",
            name = "Grok 4.7 (500k Context | $2.00/$6.00 MTok | $0.50 Cached)",
            contextWindow = 500000,
            maxOutputTokens = 65536,
            inputCostPer1M = 2.00,
            outputCostPer1M = 6.00,
            cachedInputCostPer1M = 0.50,
            thinking = ModelThinkingConfig(
                parameterName = "reasoning.effort",
                supportedValues = listOf("low", "medium", "high", "xhigh"),
                default = "high"
            ),
            description = "xAI 500k context flagship reasoning model."
        ),
        ModelInfo(
            id = "grok-2",
            name = "Grok-2 (128k Context | $2.00/$10.00 MTok)",
            contextWindow = 128000,
            maxOutputTokens = 16384,
            inputCostPer1M = 2.00,
            outputCostPer1M = 10.00,
            description = "xAI flagship intelligence model."
        )
    )

    val grokAdapter: CustomAiServiceAdapter = object : CustomAiServiceAdapter {
        override val providerId: String = "grok"
        override val displayName: String = "xAI Grok"
        override val defaultModel: String = "grok-2"
        override val defaultBaseUrl: String = "https://api.x.ai"
        override val requiresApiKey: Boolean = true
        override val supportsBaseUrl: Boolean = false
        override val fallbackModels: List<ModelInfo> = grokFallbackModels

        override fun resolveBaseUrl(config: MultiProviderClientConfig): String = defaultBaseUrl

        override fun resolveApiKey(config: MultiProviderClientConfig): String = config.grokApiKey.orEmpty()

        override fun resolveModelName(config: MultiProviderClientConfig): String =
            config.grokModel ?: config.aiModel ?: defaultModel

        override fun createProvider(config: AppConfig, fetchModule: KNodeFetchModule): BaseAIProvider =
            GrokProvider(
                apiKey = config.grok.apiKey,
                model = config.grok.model,
                customPricing = config.customPricing,
                fetchModule = fetchModule
            )

        override suspend fun fetchModels(
            apiKey: String?,
            baseUrl: String?,
            config: MultiProviderClientConfig?,
            fetchModule: KNodeFetchModule
        ): List<ModelInfo> {
            val key = apiKey ?: config?.grokApiKey
            if (key.isNullOrBlank()) return grokFallbackModels
            val cleanBase = (baseUrl ?: GrokProvider.DEFAULT_GROK_BASE_URL).trim().trimEnd('/')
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
                logger.warn("Failed to dynamically fetch Grok models: HTTP ${res.status}")
                return grokFallbackModels
            }
            val data = BinaryObjectCodec.jsonToValue(res.text().await())
            val fetchedMap = LinkedHashMap<String, ModelInfo>()
            for (item in grokFallbackModels) fetchedMap[item.id] = item
            for (m in data["data"]?.arrayElements.orEmpty()) {
                val id = m["id"]?.asString().orEmpty()
                if (id.isNotBlank() && !fetchedMap.containsKey(id)) {
                    fetchedMap[id] = ModelInfo(
                        id = id,
                        name = "$id (xAI Discovered)",
                        contextWindow = 500000,
                        inputCostPer1M = 2.00,
                        outputCostPer1M = 6.00,
                        thinking = if ("4" in id) {
                            ModelThinkingConfig(
                                parameterName = "reasoning.effort",
                                supportedValues = listOf("low", "medium", "high", "xhigh"),
                                default = "high"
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
            val baseUrl = resolveBaseUrl(config)
            val endpoint = "$baseUrl/v1/chat/completions"
            val apiKey = resolveApiKey(config)
            try {
                if (signal?.aborted == true) return true
                val headers = linkedMapOf(
                    "Content-Type" to "application/json",
                    "Accept" to "text/event-stream"
                )
                if (apiKey.isNotBlank()) headers["Authorization"] = "Bearer $apiKey"
                val response = fetchModule.fetch(
                    endpoint,
                    KNodeFetchRequestInit(
                        method = "POST",
                        headers = headers,
                        body = KNodeBuffer.from(OpenAiWire.buildStreamRequestJson(payload)),
                        signal = signal
                    )
                ).await()
                if (!response.ok) {
                    val errBody = SseLineReader.readErrorBody(response)
                    val suffix = if (errBody.isNotEmpty()) ": ${errBody.take(160)}" else ""
                    onEvent(AiStreamEvent.Error("$displayName returned HTTP ${response.status}$suffix"))
                    return true
                }
                var sentDone = false
                SseLineReader.streamLines(response, signal) { rawLine ->
                    val trimmed = rawLine.trim()
                    if (trimmed.isEmpty() || trimmed.startsWith(":") || !trimmed.startsWith("data:")) return@streamLines true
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
                        onEvent(AiStreamEvent.Error("Malformed SSE JSON from $displayName: ${err.message}"))
                        return@streamLines false
                    }
                    if (parsed.errorMessage != null) {
                        sentDone = true
                        onEvent(AiStreamEvent.Error("$displayName error: ${parsed.errorMessage}"))
                        return@streamLines false
                    }
                    parsed.event?.let { onEvent(it) }
                    true
                }
                if (!sentDone && signal?.aborted != true) onEvent(AiStreamEvent.Done)
            } catch (err: Throwable) {
                if (err is CancellationException || err is Error) throw err
                if (signal?.aborted != true) {
                    onEvent(AiStreamEvent.Error("Cannot connect to $displayName at $baseUrl (${err.message})."))
                }
            }
            return true
        }
    }

    fun register() {
        AiProviderRegistry.register(grokAdapter)
        ModelCatalog.registerModels("grok", grokFallbackModels)
        logger.debug("Registered GrokAiProviderPlugin (grok)")
    }
}
