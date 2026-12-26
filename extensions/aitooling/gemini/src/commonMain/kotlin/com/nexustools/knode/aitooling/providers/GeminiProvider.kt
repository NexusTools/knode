package com.nexustools.knode.aitooling.providers

import com.nexustools.knode.aitooling.config.GeminiConfig
import com.nexustools.knode.aitooling.config.ModelPricing
import com.nexustools.knode.aitooling.internal.KNodeModuleAccess
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.model.KNodeFetchRequestInit
import kotlinx.coroutines.CancellationException

/**
 * Direct completion provider for Google Gemini using API key authentication.
 */
class GeminiProvider(
    private val config: GeminiConfig,
    customPricing: Map<String, ModelPricing>? = null,
    val baseUrl: String = DEFAULT_BASE_URL,
    private val fetchModule: KNodeFetchModule = KNodeModuleAccess.fetch()
) : BaseAIProvider(customPricing) {
    override val providerId: String = "gemini"
    override val model: String = config.model.ifBlank { "gemini-2.5-flash" }

    override suspend fun prompt(
        history: List<ChatHistoryItem>,
        userPrompt: String,
        options: ProviderPromptOptions?
    ): ProviderResponse {
        if (config.apiKey.isBlank()) {
            throw KNodeException(
                message = "Gemini API key is required.",
                code = "ERR_MISSING_API_KEY"
            )
        }
        val parts = model.split(":", limit = 2)
        val actualModel = parts[0]
        val thinkingLevel = parts.getOrNull(1)
        val reasoning = getEffectiveReasoning(thinkingLevel, options)
        val bodyJson = GeminiWire.buildChatRequestJson(history, userPrompt, reasoning.geminiThinkingLevel)

        val endpoint = GeminiWire.buildEndpoint(baseUrl, actualModel, streaming = false, apiKey = config.apiKey)
        val response = fetchModule.fetch(
            endpoint,
            KNodeFetchRequestInit(
                method = "POST",
                headers = GeminiWire.buildHeaders(streaming = false),
                body = KNodeBuffer.from(bodyJson)
            )
        ).await()

        val textBody = response.text().await()
        if (!response.ok) {
            throw KNodeException(
                message = "Gemini API Error (${response.status}): $textBody",
                code = "ERR_HTTP_${response.status}"
            )
        }

        val data = BinaryObjectCodec.jsonToValue(textBody)
        val responseText = data["candidates"]?.get(0)?.get("content")?.get("parts")?.arrayElements
            ?.mapNotNull { part ->
                if (part["thought"]?.asBoolean() == true) null else part["text"]?.asString()
            }
            ?.joinToString("\n")
            .orEmpty()
        val inputTokens = data["usageMetadata"]?.get("promptTokenCount")?.asInt() ?: 0
        val outputTokens = data["usageMetadata"]?.get("candidatesTokenCount")?.asInt() ?: 0
        val usage = recordUsage(inputTokens, outputTokens)

        return ProviderResponse(
            text = responseText,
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
        if (config.apiKey.isBlank()) {
            throw KNodeException(
                message = "Gemini API key is required.",
                code = "ERR_MISSING_API_KEY"
            )
        }
        val parts = model.split(":", limit = 2)
        val actualModel = parts[0]
        val thinkingLevel = parts.getOrNull(1)
        val reasoning = getEffectiveReasoning(thinkingLevel, options)
        val bodyJson = GeminiWire.buildChatRequestJson(history, userPrompt, reasoning.geminiThinkingLevel)

        val endpoint = GeminiWire.buildEndpoint(baseUrl, actualModel, streaming = true, apiKey = config.apiKey)
        val response = fetchModule.fetch(
            endpoint,
            KNodeFetchRequestInit(
                method = "POST",
                headers = GeminiWire.buildHeaders(streaming = true),
                body = KNodeBuffer.from(bodyJson)
            )
        ).await()

        if (!response.ok) {
            val errBody = SseLineReader.readErrorBody(response)
            throw KNodeException(
                message = "Gemini API Error (${response.status}): $errBody",
                code = "ERR_HTTP_${response.status}"
            )
        }

        val fullText = StringBuilder()
        var inputTokens = 0
        var outputTokens = 0
        var toolIdx = 0

        SseLineReader.streamLines(response) { rawLine ->
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || !trimmed.startsWith("data:")) return@streamLines true
            val dataStr = trimmed.removePrefix("data:").trim()
            if (dataStr == "[DONE]") return@streamLines false
            if (dataStr.isEmpty()) return@streamLines true

            val parsed = try {
                GeminiWire.parseSseJson(dataStr, toolIdx)
            } catch (err: Throwable) {
                if (err is CancellationException || err is Error) throw err
                throw KNodeException("Malformed Gemini SSE JSON line: ${err.message}", err, "ERR_SSE_PARSE")
            }
            toolIdx = parsed.nextToolIndex
            if (parsed.errorMessage != null) {
                throw KNodeException("Gemini stream error: ${parsed.errorMessage}", code = "ERR_PROVIDER_STREAM")
            }
            for (delta in parsed.deltas) {
                delta.reasoningContent?.let { r -> options?.onReasoningToken?.invoke(r) }
                delta.content?.let { t ->
                    fullText.append(t)
                    onToken(t)
                }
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

    companion object {
        const val DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com"
    }
}
