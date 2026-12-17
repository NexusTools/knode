package com.nexustools.knode.aitooling.providers

import com.nexustools.knode.aitooling.auth.GoogleOAuthManager
import com.nexustools.knode.aitooling.config.GeminiConfig
import com.nexustools.knode.aitooling.config.ModelPricing
import com.nexustools.knode.aitooling.internal.KNodeModuleAccess
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.CancellationException

/**
 * Direct completion provider for Google Gemini supporting API key auth, Google One OAuth,
 * and automatic 1-hour quota backoff per model when Google One OAuth exhausts quota.
 */
class GeminiProvider(
    private val config: GeminiConfig,
    private val oauthManager: GoogleOAuthManager? = null,
    customPricing: Map<String, ModelPricing>? = null,
    private val isGoogleOne: Boolean = false,
    private val baseUrl: String = "https://generativelanguage.googleapis.com",
    private val fetchModule: KNodeFetchModule = KNodeModuleAccess.fetch()
) : BaseAIProvider(customPricing) {
    override val providerId: String = if (isGoogleOne) "gemini-googleone" else "gemini"
    override val model: String = config.model.ifBlank { "gemini-2.5-flash" }

    override suspend fun prompt(
        history: List<ChatHistoryItem>,
        userPrompt: String,
        options: ProviderPromptOptions?
    ): ProviderResponse {
        val parts = model.split(":", limit = 2)
        val actualModel = parts[0]
        val thinkingLevel = parts.getOrNull(1)
        val reasoning = getEffectiveReasoning(thinkingLevel, options)
        val effectiveThinkingLevel = reasoning.geminiThinkingLevel
        val bodyJson = GeminiWire.buildChatRequestJson(history, userPrompt, effectiveThinkingLevel)

        val resetTime = getQuotaResetTime(actualModel)
        val isQuotaExhausted = KNodeModuleAccess.nowMillis() < resetTime

        if (oauthManager != null && config.oauthTokens != null && (isGoogleOne || !isQuotaExhausted)) {
            try {
                val accessToken = oauthManager.getValidAccessToken(config.oauthTokens)
                return executePromptRequest(actualModel, bodyJson, apiKey = null, oauthToken = accessToken)
            } catch (oauthErr: Throwable) {
                if (oauthErr is CancellationException) throw oauthErr
                if (isQuotaError(oauthErr)) {
                    setQuotaResetTime(actualModel, KNodeModuleAccess.nowMillis() + 3_600_000L)
                }
                if (config.apiKey.isBlank()) throw oauthErr
            }
        }

        if (config.apiKey.isBlank()) {
            throw KNodeException(
                message = "Gemini Provider is not authenticated. Please provide an API key or sign in with Google.",
                code = "ERR_GEMINI_UNAUTHENTICATED"
            )
        }

        return executePromptRequest(actualModel, bodyJson, apiKey = config.apiKey, oauthToken = null)
    }

    override suspend fun promptStream(
        history: List<ChatHistoryItem>,
        userPrompt: String,
        onToken: (String) -> Unit,
        options: ProviderPromptOptions?
    ): ProviderResponse {
        val parts = model.split(":", limit = 2)
        val actualModel = parts[0]
        val thinkingLevel = parts.getOrNull(1)
        val reasoning = getEffectiveReasoning(thinkingLevel, options)
        val effectiveThinkingLevel = reasoning.geminiThinkingLevel
        val bodyJson = GeminiWire.buildChatRequestJson(history, userPrompt, effectiveThinkingLevel)

        val resetTime = getQuotaResetTime(actualModel)
        val isQuotaExhausted = KNodeModuleAccess.nowMillis() < resetTime

        if (oauthManager != null && config.oauthTokens != null && (isGoogleOne || !isQuotaExhausted)) {
            try {
                val accessToken = oauthManager.getValidAccessToken(config.oauthTokens)
                return executeStreamRequest(actualModel, bodyJson, apiKey = null, oauthToken = accessToken, onToken = onToken, options = options)
            } catch (oauthErr: Throwable) {
                if (oauthErr is CancellationException) throw oauthErr
                if (isQuotaError(oauthErr)) {
                    setQuotaResetTime(actualModel, KNodeModuleAccess.nowMillis() + 3_600_000L)
                }
                if (config.apiKey.isBlank()) throw oauthErr
            }
        }

        if (config.apiKey.isBlank()) {
            throw KNodeException(
                message = "Gemini Provider is not authenticated. Please provide an API key or sign in with Google.",
                code = "ERR_GEMINI_UNAUTHENTICATED"
            )
        }

        return executeStreamRequest(actualModel, bodyJson, apiKey = config.apiKey, oauthToken = null, onToken = onToken, options = options)
    }

    private suspend fun executePromptRequest(
        actualModel: String,
        bodyJson: String,
        apiKey: String?,
        oauthToken: String?
    ): ProviderResponse {
        val endpoint = GeminiWire.buildEndpoint(baseUrl, actualModel, streaming = false, apiKey = apiKey, oauthToken = oauthToken)
        val response = fetchModule.fetch(
            endpoint,
            KNodeFetchRequestInit(
                method = "POST",
                headers = GeminiWire.buildHeaders(oauthToken, streaming = false),
                body = KNodeBuffer.from(bodyJson)
            )
        ).await()

        val textBody = response.text().await()
        if (!response.ok) {
            val label = if (oauthToken != null) "Gemini OAuth API Error" else "Gemini API Error"
            throw KNodeException(
                message = "$label (${response.status}): $textBody",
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

    private suspend fun executeStreamRequest(
        actualModel: String,
        bodyJson: String,
        apiKey: String?,
        oauthToken: String?,
        onToken: (String) -> Unit,
        options: ProviderPromptOptions?
    ): ProviderResponse {
        val endpoint = GeminiWire.buildEndpoint(baseUrl, actualModel, streaming = true, apiKey = apiKey, oauthToken = oauthToken)
        val response = fetchModule.fetch(
            endpoint,
            KNodeFetchRequestInit(
                method = "POST",
                headers = GeminiWire.buildHeaders(oauthToken, streaming = true),
                body = KNodeBuffer.from(bodyJson)
            )
        ).await()

        if (!response.ok) {
            val errBody = SseLineReader.readErrorBody(response)
            val label = if (oauthToken != null) "Gemini OAuth API Error" else "Gemini API Error"
            throw KNodeException(
                message = "$label (${response.status}): $errBody",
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
                if (err is CancellationException) throw err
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

    private fun isQuotaError(err: Throwable): Boolean {
        val msg = err.message.orEmpty()
        return "429" in msg || "quota" in msg.lowercase() || "RESOURCE_EXHAUSTED" in msg
    }

    companion object {
        private val quotaLock = KNodePlatformLock()
        private val googleOneQuotaResetTimes = LinkedHashMap<String, Long>()

        fun getQuotaResetTime(model: String): Long = quotaLock.withLock {
            googleOneQuotaResetTimes[model] ?: 0L
        }

        fun setQuotaResetTime(model: String, resetAtMillis: Long) {
            quotaLock.withLock {
                googleOneQuotaResetTimes[model] = resetAtMillis
            }
        }

        fun clearQuotaResetTimes() {
            quotaLock.withLock {
                googleOneQuotaResetTimes.clear()
            }
        }
    }
}
