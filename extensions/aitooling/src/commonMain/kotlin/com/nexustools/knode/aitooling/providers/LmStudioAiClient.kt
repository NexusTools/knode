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
 * Multi-provider streaming AI client supporting LM Studio, OpenAI, Anthropic Claude,
 * Google Gemini (API Key & Google One OAuth), xAI Grok, Custom OpenAI, Custom Claude,
 * and registered [CustomAiServiceAdapter]s.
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
     * Queries available model IDs from the active provider's `/models` endpoint or [ModelCatalog].
     */
    suspend fun fetchAvailableModels(): List<String> {
        val provider = getActiveProvider()
        val apiKey = getApiKey()
        val baseUrl = getBaseUrl()

        val customAdapter = AiProviderRegistry.getProvider(provider)
        if (customAdapter != null) {
            try {
                val list = customAdapter.fetchModels(apiKey, baseUrl, getConfig())
                val ids = list?.map { it.id }?.filter { it.isNotBlank() }.orEmpty()
                if (ids.isNotEmpty()) return ids
            } catch (err: Throwable) {
                if (err is CancellationException) throw err
                KNodeModuleAccess.logger.warn("Custom provider '$provider' model discovery failed:", err.message ?: err.toString())
            }
            if (customAdapter.fallbackModels.isNotEmpty()) {
                return customAdapter.fallbackModels.map { it.id }
            }
            return listOf(getModelName())
        }

        if (provider != "lmstudio" && provider != "custom-openai") {
            val models = ModelCatalog.fetchAvailableModels(provider, apiKey, baseUrl, fetchModule)
            if (models.isNotEmpty()) {
                return models.map { it.id }
            }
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
                KNodeModuleAccess.logger.warn("LM Studio /v1/models returned HTTP ${res.status}")
            }
            val fallbacks = ModelCatalog.getFallbackModels(provider).map { it.id }
            fallbacks.ifEmpty { listOf(getModelName()) }
        } catch (err: Throwable) {
            if (err is CancellationException) throw err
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
        val provider = getActiveProvider()
        val baseUrl = getBaseUrl()
        val payload = buildRequestPayload(messages, reasoningMode)
        lastRequestPayload = payload

        val hasDirectUrlOverride = !urlOverrideGetter?.invoke().isNullOrBlank()

        val customHandler = customStreamHandler
        if (customHandler != null) {
            lastRequestUrl = "$baseUrl/v1/chat/completions"
            customHandler(payload, baseUrl, onEvent, signal)
            return
        }

        val customAdapter = AiProviderRegistry.getProvider(provider)
        if (customAdapter != null && !hasDirectUrlOverride) {
            lastRequestUrl = "$baseUrl/custom/${customAdapter.providerId}"
            val handled = customAdapter.streamToolChatCompletion(payload, getConfig(), onEvent, signal)
            if (handled) return
        }

        when {
            hasDirectUrlOverride ||
                provider == "lmstudio" ||
                provider == "openai" ||
                provider == "grok" ||
                provider == "custom-openai" ||
                provider.isBlank() -> streamOpenAiCompatible(payload, baseUrl, onEvent, signal)

            provider == "claude" || provider == "custom-claude" ->
                streamClaudeCompatible(payload, baseUrl, onEvent, signal)

            provider == "gemini" || provider == "gemini-googleone" ->
                streamGeminiCompatible(payload, baseUrl, onEvent, signal)

            else -> streamOpenAiCompatible(payload, baseUrl, onEvent, signal)
        }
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
                    if (err is CancellationException) throw err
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
            if (err is CancellationException) throw err
            if (signal?.aborted != true) {
                onEvent(AiStreamEvent.Error("Cannot connect to $providerLabel at $baseUrl (${err.message})."))
            }
        }
    }

    private suspend fun streamClaudeCompatible(
        payload: AiStreamRequestPayload,
        baseUrl: String,
        onEvent: suspend (AiStreamEvent) -> Unit,
        signal: KNodeAbortSignal?
    ) {
        val endpoint = "$baseUrl/v1/messages"
        lastRequestUrl = endpoint
        val apiKey = getApiKey()
        if (apiKey.isBlank()) {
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
                    if (err is CancellationException) throw err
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
            if (err is CancellationException) throw err
            if (signal?.aborted != true) {
                onEvent(AiStreamEvent.Error("Claude error: ${err.message}"))
            }
        }
    }

    private suspend fun streamGeminiCompatible(
        payload: AiStreamRequestPayload,
        baseUrl: String,
        onEvent: suspend (AiStreamEvent) -> Unit,
        signal: KNodeAbortSignal?
    ) {
        val modelId = payload.model.substringBefore(":").ifBlank { "gemini-2.5-flash" }
        val apiKey = getApiKey()
        val oauthToken = getConfig().geminiOAuthTokens?.accessToken
        val endpoint = GeminiWire.buildEndpoint(
            baseUrl = baseUrl,
            modelId = modelId,
            streaming = true,
            apiKey = apiKey,
            oauthToken = oauthToken
        )
        lastRequestUrl = endpoint

        if (apiKey.isBlank() && oauthToken.isNullOrBlank()) {
            onEvent(
                AiStreamEvent.Error(
                    "Google Gemini API Key or OAuth sign-in is not configured. Open AI Settings to configure Gemini."
                )
            )
            return
        }

        try {
            if (signal?.aborted == true) return
            val headers = GeminiWire.buildHeaders(oauthToken, streaming = true)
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
                return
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
                    if (err is CancellationException) throw err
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
            if (err is CancellationException) throw err
            if (signal?.aborted != true) {
                onEvent(AiStreamEvent.Error("Gemini stream error: ${err.message}"))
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
