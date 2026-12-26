package com.nexustools.knode.aitooling.providers

import com.nexustools.knode.aitooling.config.ModelPricing
import com.nexustools.knode.aitooling.internal.KNodeModuleAccess
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.model.KNodeFetchRequestInit
import kotlinx.coroutines.CancellationException

/**
 * Direct completion provider for Anthropic Claude (`/v1/messages`).
 */
open class ClaudeProvider(
    apiKey: String,
    override val model: String = "claude-3-5-sonnet-20241022",
    customPricing: Map<String, ModelPricing>? = null,
    baseUrl: String? = null,
    protected val fetchModule: KNodeFetchModule = KNodeModuleAccess.fetch()
) : BaseAIProvider(customPricing) {
    override val providerId: String = "claude"

    protected val resolvedApiKey: String = apiKey.trim()
    val baseUrl: String = (baseUrl?.takeIf { it.isNotBlank() } ?: DEFAULT_BASE_URL).trim().trimEnd('/')

    init {
        if (this.baseUrl == DEFAULT_BASE_URL && resolvedApiKey.isBlank()) {
            throw KNodeException(
                message = "Anthropic Claude API key is required for $DEFAULT_BASE_URL.",
                code = "ERR_MISSING_API_KEY"
            )
        }
    }

    private fun messagesEndpoint(): String =
        if (baseUrl.endsWith("/v1")) "$baseUrl/messages" else "$baseUrl/v1/messages"

    override suspend fun prompt(
        history: List<ChatHistoryItem>,
        userPrompt: String,
        options: ProviderPromptOptions?
    ): ProviderResponse {
        val parts = model.split(":", limit = 2)
        val actualModel = parts[0]
        val thinkingMode = parts.getOrNull(1)
        val reasoning = getEffectiveReasoning(thinkingMode, options)
        val bodyJson = AnthropicWire.buildChatRequestJson(
            modelId = actualModel,
            history = history,
            userPrompt = userPrompt,
            reasoning = reasoning,
            stream = false
        )

        val response = fetchModule.fetch(
            messagesEndpoint(),
            KNodeFetchRequestInit(
                method = "POST",
                headers = AnthropicWire.buildHeaders(resolvedApiKey, streaming = false),
                body = KNodeBuffer.from(bodyJson)
            )
        ).await()

        val textBody = response.text().await()
        if (!response.ok) {
            throw KNodeException(
                message = "Claude API Error (${response.status}): $textBody",
                code = "ERR_HTTP_${response.status}"
            )
        }

        val parsed = BinaryObjectCodec.jsonToValue(textBody)
        val text = parsed["content"]?.arrayElements
            ?.mapNotNull { block ->
                if (block["type"]?.asString() == "text") block["text"]?.asString() else null
            }
            ?.joinToString("\n")
            .orEmpty()
        val inputTokens = parsed["usage"]?.get("input_tokens")?.asInt() ?: 0
        val outputTokens = parsed["usage"]?.get("output_tokens")?.asInt() ?: 0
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
        val parts = model.split(":", limit = 2)
        val actualModel = parts[0]
        val thinkingMode = parts.getOrNull(1)
        val reasoning = getEffectiveReasoning(thinkingMode, options)
        val bodyJson = AnthropicWire.buildChatRequestJson(
            modelId = actualModel,
            history = history,
            userPrompt = userPrompt,
            reasoning = reasoning,
            stream = true
        )

        val response = fetchModule.fetch(
            messagesEndpoint(),
            KNodeFetchRequestInit(
                method = "POST",
                headers = AnthropicWire.buildHeaders(resolvedApiKey, streaming = true),
                body = KNodeBuffer.from(bodyJson)
            )
        ).await()

        if (!response.ok) {
            val errBody = SseLineReader.readErrorBody(response)
            throw KNodeException(
                message = "Claude Stream API Error (${response.status}): $errBody",
                code = "ERR_HTTP_${response.status}"
            )
        }

        val fullText = StringBuilder()
        var inputTokens = 0
        var outputTokens = 0
        var toolIdx = -1

        SseLineReader.streamLines(response) { rawLine ->
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || !trimmed.startsWith("data:")) return@streamLines true
            val dataStr = trimmed.removePrefix("data:").trim()
            if (dataStr == "[DONE]") return@streamLines false
            if (dataStr.isEmpty()) return@streamLines true

            val parsed = try {
                AnthropicWire.parseSseJson(dataStr, toolIdx)
            } catch (err: Throwable) {
                if (err is CancellationException || err is Error) throw err
                throw KNodeException("Malformed Claude SSE JSON line: ${err.message}", err, "ERR_SSE_PARSE")
            }
            toolIdx = parsed.nextToolCallIndex
            if (parsed.errorMessage != null) {
                throw KNodeException("Claude stream error: ${parsed.errorMessage}", code = "ERR_PROVIDER_STREAM")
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

    companion object {
        const val DEFAULT_BASE_URL = "https://api.anthropic.com"
    }
}
