package com.nexustools.knode.aitooling.lmstudio

import com.nexustools.knode.aitooling.catalog.ModelCatalog
import com.nexustools.knode.aitooling.catalog.ModelInfo
import com.nexustools.knode.aitooling.config.AppConfig
import com.nexustools.knode.aitooling.providers.AiProviderRegistry
import com.nexustools.knode.aitooling.providers.AiStreamEvent
import com.nexustools.knode.aitooling.providers.AiStreamRequestPayload
import com.nexustools.knode.aitooling.providers.BaseAIProvider
import com.nexustools.knode.aitooling.providers.CustomAiServiceAdapter
import com.nexustools.knode.aitooling.providers.LMStudioProvider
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
 * Built-in provider plugin registering `"lmstudio"` local OpenAI-compatible adapter and model
 * catalog entries into [AiProviderRegistry] and [ModelCatalog].
 */
object LmStudioAiProviderPlugin {
    private val logger = NullLogger("aitooling", "lmstudio")

    val lmStudioFallbackModels: List<ModelInfo> = listOf(
        ModelInfo(
            id = "local-model",
            name = "Local Loaded Model (LM Studio)",
            contextWindow = 32768,
            maxOutputTokens = 8192,
            inputCostPer1M = 0.0,
            outputCostPer1M = 0.0,
            description = "Default currently loaded local LM Studio model."
        )
    )

    val lmStudioAdapter: CustomAiServiceAdapter = object : CustomAiServiceAdapter {
        override val providerId: String = "lmstudio"
        override val displayName: String = "LM Studio"
        override val defaultModel: String = "local-model"
        override val defaultBaseUrl: String = LMStudioProvider.DEFAULT_LMSTUDIO_BASE_URL
        override val requiresApiKey: Boolean = false
        override val supportsBaseUrl: Boolean = true
        override val fallbackModels: List<ModelInfo> = lmStudioFallbackModels

        override fun resolveBaseUrl(config: MultiProviderClientConfig): String {
            val configured = config.lmStudioUrl?.trim()?.takeIf { it.isNotEmpty() } ?: defaultBaseUrl
            return LMStudioProvider.normalizeBaseUrl(configured)
        }

        override fun resolveApiKey(config: MultiProviderClientConfig): String = ""

        override fun resolveModelName(config: MultiProviderClientConfig): String =
            config.aiModel?.takeIf { it.isNotBlank() } ?: defaultModel

        override fun createProvider(config: AppConfig, fetchModule: KNodeFetchModule): BaseAIProvider =
            LMStudioProvider(
                baseUrl = config.lmStudioTarget.baseUrl.ifBlank { defaultBaseUrl },
                model = config.lmStudioTarget.model.ifBlank { defaultModel },
                customPricing = config.customPricing,
                fetchModule = fetchModule
            )

        override suspend fun fetchModels(
            apiKey: String?,
            baseUrl: String?,
            config: MultiProviderClientConfig?,
            fetchModule: KNodeFetchModule
        ): List<ModelInfo> {
            val resolvedBase = LMStudioProvider.normalizeBaseUrl(
                baseUrl?.trim()?.takeIf { it.isNotEmpty() }
                    ?: config?.lmStudioUrl?.trim()?.takeIf { it.isNotEmpty() }
                    ?: LMStudioProvider.DEFAULT_LMSTUDIO_BASE_URL
            )
            val res = try {
                fetchModule.fetch(
                    "$resolvedBase/models",
                    KNodeFetchRequestInit(
                        method = "GET",
                        headers = mapOf("Accept" to "application/json")
                    )
                ).await()
            } catch (err: Throwable) {
                if (err is CancellationException || err is Error) throw err
                logger.warn("LM Studio /models unreachable at $resolvedBase: ${err.message}")
                return lmStudioFallbackModels
            }
            if (!res.ok) {
                logger.warn("Failed to dynamically fetch LM Studio models: HTTP ${res.status}")
                return lmStudioFallbackModels
            }
            val data = BinaryObjectCodec.jsonToValue(res.text().await())
            val discovered = ArrayList<ModelInfo>()
            for (m in data["data"]?.arrayElements.orEmpty()) {
                val id = m["id"]?.asString().orEmpty()
                if (id.isNotBlank()) {
                    discovered.add(
                        ModelInfo(
                            id = id,
                            name = "$id (Local LM Studio)",
                            contextWindow = m["context_length"]?.asInt() ?: 32768,
                            maxOutputTokens = 8192,
                            inputCostPer1M = 0.0,
                            outputCostPer1M = 0.0
                        )
                    )
                }
            }
            return if (discovered.isEmpty()) lmStudioFallbackModels else discovered
        }

        override suspend fun streamToolChatCompletion(
            payload: AiStreamRequestPayload,
            config: MultiProviderClientConfig,
            onEvent: suspend (AiStreamEvent) -> Unit,
            signal: KNodeAbortSignal?,
            fetchModule: KNodeFetchModule
        ): Boolean {
            val baseUrl = resolveBaseUrl(config)
            val endpoint = "$baseUrl/chat/completions"
            try {
                if (signal?.aborted == true) return true
                val response = fetchModule.fetch(
                    endpoint,
                    KNodeFetchRequestInit(
                        method = "POST",
                        headers = mapOf(
                            "Content-Type" to "application/json",
                            "Accept" to "text/event-stream"
                        ),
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
        AiProviderRegistry.register(lmStudioAdapter)
        ModelCatalog.registerModels("lmstudio", lmStudioFallbackModels)
        logger.debug("Registered LmStudioAiProviderPlugin (lmstudio)")
    }
}
