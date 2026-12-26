package com.nexustools.knode.aitooling.providers

import com.nexustools.knode.aitooling.catalog.ModelCatalog
import com.nexustools.knode.aitooling.internal.KNodeModuleAccess
import com.nexustools.knode.aitooling.tools.OpenAiToolSchema
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.model.KNodeFetchRequestInit
import kotlinx.coroutines.CancellationException

/**
 * Multi-provider streaming AI client delegating provider-specific streaming & model discovery
 * dynamically through [AiProviderRegistry], with built-in OpenAI-compatible fallback when a
 * direct URL override is supplied.
 */
class LmStudioAiClient<TContext : AiStreamClientHostContext>(
    state: TContext,
    urlOverrideGetter: (() -> String?)? = null,
    toolsSchemaGetter: ((TContext) -> List<OpenAiToolSchema>)? = null,
    systemPromptBuilder: ((TContext, AiReasoningMode) -> String)? = null,
    private val fetchModule: KNodeFetchModule = KNodeModuleAccess.fetch()
) : AbstractAiStreamClient<TContext>(
    state = state,
    urlOverrideGetter = urlOverrideGetter,
    toolsSchemaGetter = toolsSchemaGetter,
    systemPromptBuilder = systemPromptBuilder
) {
    /**
     * Queries available model IDs from the active registered provider adapter or `/v1/models` fallback.
     */
    suspend fun fetchAvailableModels(): List<String> {
        val provider = getActiveProvider()
        val apiKey = getApiKey()
        val baseUrl = getBaseUrl()

        val adapter = AiProviderRegistry.getProvider(provider)
        if (adapter != null) {
            try {
                val list = adapter.fetchModels(apiKey, baseUrl, getConfig(), fetchModule)
                val ids = list?.map { it.id }?.filter { it.isNotBlank() }.orEmpty()
                if (ids.isNotEmpty()) return ids
            } catch (err: Throwable) {
                if (err is CancellationException || err is Error) throw err
                KNodeModuleAccess.logger.warn("Provider '$provider' model discovery failed:", err.message ?: err.toString())
            }
            if (adapter.fallbackModels.isNotEmpty()) {
                return adapter.fallbackModels.map { it.id }
            }
            return listOf(getModelName())
        }

        val models = ModelCatalog.fetchAvailableModels(provider, apiKey, baseUrl, fetchModule)
        if (models.isNotEmpty() && models.firstOrNull()?.id != "default-model") {
            return models.map { it.id }
        }

        return try {
            val headers = linkedMapOf("Accept" to "application/json")
            if (apiKey.isNotBlank()) headers["Authorization"] = "Bearer $apiKey"
            val res = fetchModule.fetch(
                "$baseUrl/v1/models",
                KNodeFetchRequestInit(method = "GET", headers = headers)
            ).await()
            if (res.ok) {
                val parsed = BinaryObjectCodec.jsonToValue(res.text().await())
                val ids = parsed["data"]?.arrayElements
                    ?.mapNotNull { it["id"]?.asString()?.takeIf { id -> id.isNotBlank() } }
                    .orEmpty()
                if (ids.isNotEmpty()) return ids
            } else {
                KNodeModuleAccess.logger.warn("$baseUrl/v1/models returned HTTP ${res.status}")
            }
            val fallbacks = ModelCatalog.getFallbackModels(provider).map { it.id }
            fallbacks.ifEmpty { listOf(getModelName()) }
        } catch (err: Throwable) {
            if (err is CancellationException || err is Error) throw err
            KNodeModuleAccess.logger.warn("Failed to query $baseUrl/v1/models:", err.message ?: err.toString())
            val fallbacks = ModelCatalog.getFallbackModels(provider).map { it.id }
            fallbacks.ifEmpty { listOf(getModelName()) }
        }
    }

    override suspend fun streamChatCompletion(
        messages: List<AiChatMessage>,
        reasoningMode: AiReasoningMode,
        onEvent: suspend (AiStreamEvent) -> Unit,
        signal: KNodeAbortSignal?
    ) {
        streamWithEffort(messages, reasoningMode, null, onEvent, signal)
    }

    override suspend fun streamChatCompletionWithEffort(
        messages: List<AiChatMessage>,
        reasoningMode: AiReasoningMode,
        explicitEffortOverride: String?,
        onEvent: suspend (AiStreamEvent) -> Unit,
        signal: KNodeAbortSignal?
    ) {
        streamWithEffort(messages, reasoningMode, explicitEffortOverride, onEvent, signal)
    }

    private suspend fun streamWithEffort(
        messages: List<AiChatMessage>,
        reasoningMode: AiReasoningMode,
        explicitEffortOverride: String?,
        onEvent: suspend (AiStreamEvent) -> Unit,
        signal: KNodeAbortSignal?
    ) {
        val provider = getActiveProvider()
        val baseUrl = getBaseUrl()
        val payload = buildRequestPayload(messages, reasoningMode, explicitEffortOverride)
        lastRequestPayload = payload

        val hasDirectUrlOverride = !urlOverrideGetter?.invoke().isNullOrBlank()

        val customHandler = customStreamHandler
        if (customHandler != null) {
            lastRequestUrl = "$baseUrl/v1/chat/completions"
            customHandler(payload, baseUrl, onEvent, signal)
            return
        }

        val adapter = AiProviderRegistry.getProvider(provider)
        if (adapter != null && !hasDirectUrlOverride) {
            lastRequestUrl = "$baseUrl/custom/${adapter.providerId}"
            val handled = adapter.streamToolChatCompletion(payload, getConfig(), onEvent, signal, fetchModule)
            if (handled) return
        }

        if (hasDirectUrlOverride || adapter == null) {
            streamOpenAiCompatible(payload, baseUrl, onEvent, signal)
            return
        }

        onEvent(AiStreamEvent.Error("AI provider '$provider' adapter did not handle streamToolChatCompletion."))
    }

    private suspend fun streamOpenAiCompatible(
        payload: AiStreamRequestPayload,
        baseUrl: String,
        onEvent: suspend (AiStreamEvent) -> Unit,
        signal: KNodeAbortSignal?
    ) {
        val endpoint = "$baseUrl/v1/chat/completions"
        lastRequestUrl = endpoint
        val apiKey = getApiKey()
        val providerLabel = getProviderDisplayName()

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

    companion object {
        var customStreamHandler: (suspend (
            payload: AiStreamRequestPayload,
            baseUrl: String,
            onEvent: suspend (AiStreamEvent) -> Unit,
            signal: KNodeAbortSignal?
        ) -> Unit)? = null

        var lastRequestPayload: AiStreamRequestPayload? = null
        var lastRequestUrl: String? = null
    }
}
