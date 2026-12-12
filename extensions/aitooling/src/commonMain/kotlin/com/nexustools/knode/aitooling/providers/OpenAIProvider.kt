package com.nexustools.knode.aitooling.providers

import com.nexustools.knode.aitooling.config.ModelPricing
import com.nexustools.knode.aitooling.internal.KNodeModuleAccess
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.model.KNodeFetchRequestInit

/**
 * Direct completion provider for OpenAI (`/v1/chat/completions`) and compatible endpoints.
 */
open class OpenAIProvider(
    apiKey: String,
    override val model: String = "gpt-4o",
    customPricing: Map<String, ModelPricing>? = null,
    baseUrl: String? = null,
    protected val fetchModule: KNodeFetchModule = KNodeModuleAccess.fetch()
) : BaseAIProvider(customPricing) {
    override val providerId: String = "openai"

    protected val resolvedApiKey: String = apiKey.ifBlank { "dummy-key-for-local" }
    val baseUrl: String = (baseUrl ?: "https://api.openai.com/v1").trim().trimEnd('/')

    override suspend fun prompt(
        history: List<ChatHistoryItem>,
        userPrompt: String,
        options: ProviderPromptOptions?
    ): ProviderResponse {
        val parts = model.split(":", limit = 2)
        val actualModel = parts[0]
        val thinkingEffort = parts.getOrNull(1)
        val reasoning = getEffectiveReasoning(thinkingEffort, options)
        val messages = OpenAiWire.buildHistoryMessages(history, userPrompt)

        val payloadFields = linkedMapOf<String, BinaryValue>(
            "model" to BinaryValue.ofString(actualModel),
            "messages" to BinaryValue.ofArray(messages)
        )
        reasoning.openaiEffort?.let { effort ->
            payloadFields["reasoning"] = BinaryValue.ofObject(mapOf("effort" to BinaryValue.ofString(effort)))
            payloadFields["reasoning_effort"] = BinaryValue.ofString(effort)
        }

        val endpoint = "$baseUrl/chat/completions"
        val response = fetchModule.fetch(
            endpoint,
            KNodeFetchRequestInit(
                method = "POST",
                headers = mapOf(
                    "Content-Type" to "application/json",
                    "Accept" to "application/json",
                    "Authorization" to "Bearer $resolvedApiKey"
                ),
                body = KNodeBuffer.from(BinaryObjectCodec.valueToJson(BinaryValue.ofObject(payloadFields)))
            )
        ).await()

        val textBody = response.text().await()
        if (!response.ok) {
            throw KNodeException(
                message = "OpenAI API Error (${response.status}): $textBody",
                code = "ERR_HTTP_${response.status}"
            )
        }

        val parsed = BinaryObjectCodec.jsonToValue(textBody)
        val text = parsed["choices"]?.get(0)?.get("message")?.get("content")?.asString().orEmpty()
        val inputTokens = parsed["usage"]?.get("prompt_tokens")?.asInt() ?: 0
        val outputTokens = parsed["usage"]?.get("completion_tokens")?.asInt() ?: 0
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
        val thinkingEffort = parts.getOrNull(1)
        val reasoning = getEffectiveReasoning(thinkingEffort, options)
        val messages = OpenAiWire.buildHistoryMessages(history, userPrompt)

        val payloadFields = linkedMapOf<String, BinaryValue>(
            "model" to BinaryValue.ofString(actualModel),
            "messages" to BinaryValue.ofArray(messages),
            "stream" to BinaryValue.ofBoolean(true),
            "stream_options" to BinaryValue.ofObject(mapOf("include_usage" to BinaryValue.ofBoolean(true)))
        )
        reasoning.openaiEffort?.let { effort ->
            payloadFields["reasoning_effort"] = BinaryValue.ofString(effort)
        }

        val endpoint = "$baseUrl/chat/completions"
        val response = fetchModule.fetch(
            endpoint,
            KNodeFetchRequestInit(
                method = "POST",
                headers = mapOf(
                    "Content-Type" to "application/json",
                    "Accept" to "text/event-stream",
                    "Authorization" to "Bearer $resolvedApiKey"
                ),
                body = KNodeBuffer.from(BinaryObjectCodec.valueToJson(BinaryValue.ofObject(payloadFields)))
            )
        ).await()

        if (!response.ok) {
            val errBody = SseLineReader.readErrorBody(response)
            throw KNodeException(
                message = "OpenAI Stream API Error (${response.status}): $errBody",
                code = "ERR_HTTP_${response.status}"
            )
        }

        val fullText = StringBuilder()
        var inputTokens = 0
        var outputTokens = 0

        SseLineReader.streamLines(response) { rawLine ->
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || !trimmed.startsWith("data:")) return@streamLines true
            val dataStr = trimmed.removePrefix("data:").trim()
            if (dataStr == "[DONE]") return@streamLines false
            if (dataStr.isEmpty()) return@streamLines true

            val parsed = try {
                OpenAiWire.parseSseJson(dataStr)
            } catch (err: Throwable) {
                throw KNodeException("Malformed OpenAI SSE JSON line: ${err.message}", err, "ERR_SSE_PARSE")
            }
            if (parsed.errorMessage != null) {
                throw KNodeException("OpenAI stream error: ${parsed.errorMessage}", code = "ERR_PROVIDER_STREAM")
            }
            parsed.event?.reasoningContent?.let { r -> options?.onReasoningToken?.invoke(r) }
            parsed.event?.content?.let { c ->
                fullText.append(c)
                onToken(c)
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
}
