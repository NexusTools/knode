package com.nexustools.knode.aitooling.antigravity

import com.nexustools.knode.aitooling.config.ModelPricing
import com.nexustools.knode.aitooling.providers.BaseAIProvider
import com.nexustools.knode.aitooling.providers.ChatHistoryItem
import com.nexustools.knode.aitooling.providers.ProviderPromptOptions
import com.nexustools.knode.aitooling.providers.ProviderResponse

/**
 * Direct completion provider backed by Antigravity's sanctioned Connect HTTP+JSON service,
 * `agy` CLI bridge, or Python SDK bridge.
 */
class AntigravityProvider(
    override val providerId: String = "antigravity",
    model: String = DEFAULT_MODEL,
    customPricing: Map<String, ModelPricing>? = null,
    private val serviceBridge: AntigravityConversationServiceBridge? = null,
    private val cliBridge: AntigravityCliBridge? = null,
    private val pythonBridge: AntigravityPythonSdkBridge? = null
) : BaseAIProvider(customPricing) {
    override val model: String = model.ifBlank { DEFAULT_MODEL }

    override suspend fun prompt(
        history: List<ChatHistoryItem>,
        userPrompt: String,
        options: ProviderPromptOptions?
    ): ProviderResponse {
        val reasoning = getEffectiveReasoning(options = options)
        val rawResponse = when (providerId) {
            "antigravity-cli" -> (cliBridge ?: AntigravityCliBridge()).prompt(
                model = model,
                history = history,
                userPrompt = userPrompt,
                options = options
            )
            "antigravity-python" -> (pythonBridge ?: AntigravityPythonSdkBridge()).prompt(
                model = model,
                history = history,
                userPrompt = userPrompt,
                options = options
            )
            else -> (serviceBridge ?: AntigravityConversationServiceBridge()).sendMessage(
                model = model,
                history = history,
                userPrompt = userPrompt,
                reasoningEffort = reasoning.openaiEffort
            )
        }
        val usage = recordUsage(rawResponse.inputTokens, rawResponse.outputTokens)
        return rawResponse.copy(costUSD = usage.totalCostUSD)
    }

    override suspend fun promptStream(
        history: List<ChatHistoryItem>,
        userPrompt: String,
        onToken: (String) -> Unit,
        options: ProviderPromptOptions?
    ): ProviderResponse {
        val fullText = StringBuilder()
        when (providerId) {
            "antigravity-cli" -> {
                val bridge = cliBridge ?: AntigravityCliBridge()
                bridge.streamChat(
                    model = model,
                    history = history,
                    userPrompt = userPrompt,
                    reasoningEffort = getEffectiveReasoning(options = options).openaiEffort,
                    onEvent = { ev ->
                        if (ev is com.nexustools.knode.aitooling.providers.AiStreamEvent.Delta) {
                            ev.reasoningContent?.let { r -> options?.onReasoningToken?.invoke(r) }
                            ev.content?.let { t ->
                                fullText.append(t)
                                onToken(t)
                            }
                        }
                    }
                )
                val usage = recordUsage(0, 0)
                return ProviderResponse(
                    text = fullText.toString(),
                    inputTokens = 0,
                    outputTokens = 0,
                    costUSD = usage.totalCostUSD
                )
            }
            "antigravity-python" -> {
                val bridge = pythonBridge ?: AntigravityPythonSdkBridge()
                val msgs = history.map { com.nexustools.knode.aitooling.providers.AiChatMessage(role = it.type, content = it.text) } +
                    com.nexustools.knode.aitooling.providers.AiChatMessage(role = "user", content = userPrompt)
                bridge.streamChat(
                    model = model,
                    messages = msgs,
                    reasoningEffort = getEffectiveReasoning(options = options).openaiEffort,
                    onEvent = { ev ->
                        if (ev is com.nexustools.knode.aitooling.providers.AiStreamEvent.Delta) {
                            ev.reasoningContent?.let { r -> options?.onReasoningToken?.invoke(r) }
                            ev.content?.let { t ->
                                fullText.append(t)
                                onToken(t)
                            }
                        }
                    }
                )
                val usage = recordUsage(0, 0)
                return ProviderResponse(
                    text = fullText.toString(),
                    inputTokens = 0,
                    outputTokens = 0,
                    costUSD = usage.totalCostUSD
                )
            }
            else -> {
                val response = prompt(history, userPrompt, options)
                if (response.text.isNotEmpty()) onToken(response.text)
                return response
            }
        }
    }

    companion object {
        const val DEFAULT_MODEL: String = "antigravity-gemini-3-pro"
    }
}
