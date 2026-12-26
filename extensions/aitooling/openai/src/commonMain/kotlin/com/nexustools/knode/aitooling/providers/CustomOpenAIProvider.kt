package com.nexustools.knode.aitooling.providers

import com.nexustools.knode.aitooling.config.ModelPricing
import com.nexustools.knode.aitooling.internal.KNodeModuleAccess
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.model.KNodeFetchRequestInit
import kotlinx.coroutines.CancellationException

/**
 * Direct completion provider for custom OpenAI-compatible HTTP endpoints (Ollama, vLLM, OpenRouter, etc.).
 */
class CustomOpenAIProvider(
    baseUrl: String,
    apiKey: String,
    model: String,
    customPricing: Map<String, ModelPricing>? = null,
    private val fetchModule: KNodeFetchModule = KNodeModuleAccess.fetch()
) : BaseAIProvider(customPricing) {
    override val providerId: String = "custom-openai"
    val baseUrl: String = baseUrl.trim().trimEnd('/').ifBlank { "http://localhost:1234/v1" }
    val apiKey: String = apiKey.trim()

    init {
        if ((this.baseUrl == OpenAIProvider.DEFAULT_OPENAI_BASE_URL || this.baseUrl == DEFAULT_GROK_BASE_URL) && this.apiKey.isBlank()) {
            throw KNodeException(
                message = "API key is required for ${this.baseUrl}.",
                code = "ERR_MISSING_API_KEY"
            )
        }
    }

    override val model: String = model.ifBlank { "local-model" }

    override suspend fun prompt(
        history: List<ChatHistoryItem>,
        userPrompt: String,
        options: ProviderPromptOptions?
    ): ProviderResponse {
        val bodyJson = buildRequestJson(history, userPrompt, stream = false, options = options)
        val headers = linkedMapOf("Content-Type" to "application/json", "Accept" to "application/json")
        if (apiKey.isNotEmpty()) headers["Authorization"] = "Bearer $apiKey"

        val response = fetchModule.fetch(
            "$baseUrl/chat/completions",
            KNodeFetchRequestInit(
                method = "POST",
                headers = headers,
                body = KNodeBuffer.from(bodyJson)
            )
        ).await()

        val textBody = response.text().await()
        if (!response.ok) {
            throw KNodeException("Custom OpenAI API Error (${response.status}): $textBody", code = "ERR_HTTP_${response.status}")
        }

        val data = BinaryObjectCodec.jsonToValue(textBody)
        val choice = data["choices"]?.get(0)
        val text = choice?.get("message")?.get("content")?.asString() ?: choice?.get("text")?.asString().orEmpty()
        val inputTokens = data["usage"]?.get("prompt_tokens")?.asInt() ?: 0
        val outputTokens = data["usage"]?.get("completion_tokens")?.asInt() ?: 0
        val usage = recordUsage(inputTokens, outputTokens)

        return ProviderResponse(
            text = text,
            inputTokens = inputTokens,
            outputTokens = outputTokens,
            costUSD = usage.totalCostUSD
        )
    }

    override suspend fun promptStream(
        history: List<ChatHistoryItem>,
        userPrompt: String,
        onToken: (String) -> Unit,
        options: ProviderPromptOptions?
    ): ProviderResponse {
        val bodyJson = buildRequestJson(history, userPrompt, stream = true, options = options)
        val headers = linkedMapOf("Content-Type" to "application/json", "Accept" to "text/event-stream")
        if (apiKey.isNotEmpty()) headers["Authorization"] = "Bearer $apiKey"

        val response = fetchModule.fetch(
            "$baseUrl/chat/completions",
            KNodeFetchRequestInit(
                method = "POST",
                headers = headers,
                body = KNodeBuffer.from(bodyJson)
            )
        ).await()

        if (!response.ok) {
            val errBody = SseLineReader.readErrorBody(response)
            throw KNodeException("Custom OpenAI Stream API Error (${response.status}): $errBody", code = "ERR_HTTP_${response.status}")
        }

        val fullText = StringBuilder()
        var inputTokens = 0
        var outputTokens = 0

        SseLineReader.streamLines(response) { rawLine ->
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith(":") || !trimmed.startsWith("data:")) return@streamLines true
            val dataStr = trimmed.removePrefix("data:").trim()
            if (dataStr == "[DONE]") return@streamLines false
            if (dataStr.isEmpty()) return@streamLines true

            val parsed = try {
                OpenAiWire.parseSseJson(dataStr)
            } catch (err: Throwable) {
                if (err is CancellationException || err is Error) throw err
                throw KNodeException("Malformed Custom OpenAI SSE JSON line: ${err.message}", err, "ERR_SSE_PARSE")
            }
            if (parsed.errorMessage != null) {
                throw KNodeException("Custom OpenAI stream error: ${parsed.errorMessage}", code = "ERR_PROVIDER_STREAM")
            }
            parsed.event?.reasoningContent?.let { r -> options?.onReasoningToken?.invoke(r) }
            parsed.event?.content?.let { t ->
                fullText.append(t)
                onToken(t)
            }
            parsed.inputTokens?.let { inputTokens = it }
            parsed.outputTokens?.let { outputTokens = it }
            true
        }

        val usage = recordUsage(inputTokens, outputTokens)
        return ProviderResponse(
            text = fullText.toString(),
            inputTokens = inputTokens,
            outputTokens = outputTokens,
            costUSD = usage.totalCostUSD
        )
    }

    private fun buildRequestJson(
        history: List<ChatHistoryItem>,
        userPrompt: String,
        stream: Boolean,
        options: ProviderPromptOptions?
    ): String {
        val parts = model.split(":", limit = 2)
        val actualModel = parts[0].ifBlank { "local-model" }
        val thinkingSuffix = parts.getOrNull(1)
        val reasoning = getEffectiveReasoning(thinkingSuffix, options)
        val messages = OpenAiWire.buildHistoryMessages(history, userPrompt)

        val payload = linkedMapOf<String, BinaryValue>(
            "model" to BinaryValue.ofString(actualModel),
            "messages" to BinaryValue.ofArray(messages),
            "stream" to BinaryValue.ofBoolean(stream)
        )
        if (options?.reasoningMode != null || !thinkingSuffix.isNullOrBlank() || defaultReasoningMode != null) {
            payload["reasoning_effort"] = BinaryValue.ofString(reasoning.openaiEffort ?: "none")
            if (reasoning.mode != AiReasoningMode.NONE) {
                payload["reasoning_level"] = BinaryValue.ofString(reasoning.mode.wireValue)
            } else {
                payload["max_reasoning_tokens"] = BinaryValue.ofInt(0)
            }
        }
        return BinaryObjectCodec.valueToJson(BinaryValue.ofObject(payload))
    }

    private companion object {
        const val DEFAULT_GROK_BASE_URL = "https://api.x.ai/v1"
    }
}
