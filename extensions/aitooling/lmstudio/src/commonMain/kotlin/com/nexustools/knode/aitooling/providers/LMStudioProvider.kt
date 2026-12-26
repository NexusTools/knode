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
 * Direct completion provider for local LM Studio OpenAI-compatible servers.
 */
class LMStudioProvider(
    baseUrl: String,
    model: String = "local-model",
    customPricing: Map<String, ModelPricing>? = null,
    private val fetchModule: KNodeFetchModule = KNodeModuleAccess.fetch()
) : BaseAIProvider(customPricing) {
    override val providerId: String = "lmstudio"
    override val model: String = model.ifBlank { "local-model" }
    val baseUrl: String = normalizeBaseUrl(baseUrl)

    override suspend fun prompt(
        history: List<ChatHistoryItem>,
        userPrompt: String,
        options: ProviderPromptOptions?
    ): ProviderResponse {
        val bodyJson = buildRequestJson(history, userPrompt, stream = false, options = options)
        val response = fetchModule.fetch(
            "$baseUrl/chat/completions",
            KNodeFetchRequestInit(
                method = "POST",
                headers = mapOf("Content-Type" to "application/json", "Accept" to "application/json"),
                body = KNodeBuffer.from(bodyJson)
            )
        ).await()

        val textBody = response.text().await()
        if (!response.ok) {
            throw KNodeException("LM Studio API Error (${response.status}): $textBody", code = "ERR_HTTP_${response.status}")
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
        val response = fetchModule.fetch(
            "$baseUrl/chat/completions",
            KNodeFetchRequestInit(
                method = "POST",
                headers = mapOf("Content-Type" to "application/json", "Accept" to "text/event-stream"),
                body = KNodeBuffer.from(bodyJson)
            )
        ).await()

        if (!response.ok) {
            val errBody = SseLineReader.readErrorBody(response)
            throw KNodeException("LM Studio Stream API Error (${response.status}): $errBody", code = "ERR_HTTP_${response.status}")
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
                throw KNodeException("Malformed LM Studio SSE JSON line: ${err.message}", err, "ERR_SSE_PARSE")
            }
            if (parsed.errorMessage != null) {
                throw KNodeException("LM Studio stream error: ${parsed.errorMessage}", code = "ERR_PROVIDER_STREAM")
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

    companion object {
        const val DEFAULT_LMSTUDIO_BASE_URL: String = "http://127.0.0.1:1234/v1"

        fun normalizeBaseUrl(url: String): String {
            var clean = url.trim().trimEnd('/')
            if (clean.isEmpty()) return ""
            if (!clean.endsWith("/v1")) {
                clean += "/v1"
            }
            return clean
        }
    }
}
