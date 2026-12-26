package com.nexustools.knode.aitooling.copilot

import com.nexustools.knode.aitooling.config.ModelPricing
import com.nexustools.knode.aitooling.internal.KNodeModuleAccess
import com.nexustools.knode.aitooling.providers.AiReasoningMode
import com.nexustools.knode.aitooling.providers.BaseAIProvider
import com.nexustools.knode.aitooling.providers.ChatHistoryItem
import com.nexustools.knode.aitooling.providers.OpenAiWire
import com.nexustools.knode.aitooling.providers.ProviderPromptOptions
import com.nexustools.knode.aitooling.providers.ProviderResponse
import com.nexustools.knode.aitooling.providers.SseLineReader
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.api.KNodeFetchResponse
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.model.KNodeFetchRequestInit
import kotlinx.coroutines.CancellationException

/**
 * Direct completion provider implementing the VS Code GitHub Copilot Chat protocol
 * via [CopilotSessionTokenManager] and `<apiEndpoint>/chat/completions` with automatic single-401 refresh.
 */
class CopilotProvider(
    githubOAuthToken: String,
    model: String = DEFAULT_MODEL,
    private val enterpriseHost: String? = null,
    customPricing: Map<String, ModelPricing>? = null,
    private val fetchModule: KNodeFetchModule = KNodeModuleAccess.fetch(),
    private val tokenManager: CopilotSessionTokenManager = CopilotSessionTokenManager(fetchModule = fetchModule)
) : BaseAIProvider(customPricing) {
    private val githubToken: String = githubOAuthToken.trim().ifBlank {
        throw KNodeException("GitHub OAuth token is required for Copilot provider", code = "ERR_MISSING_API_KEY")
    }

    override val providerId: String = "copilot"
    override val model: String = model.ifBlank { DEFAULT_MODEL }

    private suspend fun executeWith401Retry(
        bodyJson: String,
        stream: Boolean,
        hasVision: Boolean,
        isAgent: Boolean
    ): KNodeFetchResponse {
        var session = tokenManager.getToken(githubToken, enterpriseHost = enterpriseHost)
        var res = postChat(session.apiEndpoint, session.token, bodyJson, stream, hasVision, isAgent)
        if (res.status == 401) {
            tokenManager.invalidate(githubToken, enterpriseHost = enterpriseHost)
            session = tokenManager.getToken(githubToken, enterpriseHost = enterpriseHost, forceRefresh = true)
            res = postChat(session.apiEndpoint, session.token, bodyJson, stream, hasVision, isAgent)
        }
        return res
    }

    private suspend fun postChat(
        apiEndpoint: String,
        copilotToken: String,
        bodyJson: String,
        stream: Boolean,
        hasVision: Boolean,
        isAgent: Boolean
    ): KNodeFetchResponse {
        val base = apiEndpoint.trim().trimEnd('/')
        return fetchModule.fetch(
            "$base/chat/completions",
            KNodeFetchRequestInit(
                method = "POST",
                headers = CopilotHeaders.buildChatHeaders(
                    copilotToken = copilotToken,
                    isAgentInitiator = isAgent,
                    hasVisionContent = hasVision,
                    stream = stream
                ),
                body = KNodeBuffer.from(bodyJson)
            )
        ).await()
    }

    override suspend fun prompt(
        history: List<ChatHistoryItem>,
        userPrompt: String,
        options: ProviderPromptOptions?
    ): ProviderResponse {
        val bodyJson = buildRequestJson(history, userPrompt, stream = false, options = options)
        val hasVision = CopilotHeaders.hasVisionHistory(history) || userPrompt.contains("data:image/")
        val isAgent = history.lastOrNull()?.let { it.type == "assistant" || it.type == "tool" } == true
        val response = executeWith401Retry(bodyJson, stream = false, hasVision = hasVision, isAgent = isAgent)
        val textBody = response.text().await()
        if (!response.ok) {
            throw KNodeException("Copilot API Error (${response.status}): $textBody", code = "ERR_HTTP_${response.status}")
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
        val hasVision = CopilotHeaders.hasVisionHistory(history) || userPrompt.contains("data:image/")
        val isAgent = history.lastOrNull()?.let { it.type == "assistant" || it.type == "tool" } == true
        val response = executeWith401Retry(bodyJson, stream = true, hasVision = hasVision, isAgent = isAgent)
        if (!response.ok) {
            val errBody = SseLineReader.readErrorBody(response)
            throw KNodeException("Copilot Stream Error (${response.status}): $errBody", code = "ERR_HTTP_${response.status}")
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
                throw KNodeException("Malformed Copilot SSE JSON line: ${err.message}", err, "ERR_SSE_PARSE")
            }
            if (parsed.errorMessage != null) {
                throw KNodeException("Copilot stream error: ${parsed.errorMessage}", code = "ERR_PROVIDER_STREAM")
            }
            parsed.event?.reasoningContent?.let { options?.onReasoningToken?.invoke(it) }
            parsed.event?.content?.let {
                fullText.append(it)
                onToken(it)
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
        val actualModel = parts[0].ifBlank { DEFAULT_MODEL }
        val thinkingSuffix = parts.getOrNull(1)
        val reasoning = getEffectiveReasoning(thinkingSuffix, options)
        val messages = OpenAiWire.buildHistoryMessages(history, userPrompt)
        val payload = linkedMapOf<String, BinaryValue>(
            "model" to BinaryValue.ofString(actualModel),
            "messages" to BinaryValue.ofArray(messages),
            "stream" to BinaryValue.ofBoolean(stream)
        )
        if (options?.reasoningMode != null || !thinkingSuffix.isNullOrBlank() || defaultReasoningMode != null) {
            if (reasoning.mode != AiReasoningMode.NONE && reasoning.openaiEffort != null) {
                payload["reasoning_effort"] = BinaryValue.ofString(reasoning.openaiEffort)
            }
        }
        return BinaryObjectCodec.valueToJson(BinaryValue.ofObject(payload))
    }

    companion object {
        const val DEFAULT_MODEL: String = "gpt-4.1"
    }
}
