package com.nexustools.knode.aitooling.providers

import com.nexustools.knode.aitooling.tools.OpenAiToolSchema
import com.nexustools.knode.events.KNodeAbortSignal

/**
 * Abstract parent class for multi-provider streaming AI clients delegating provider resolution
 * dynamically through [AiProviderRegistry].
 */
abstract class AbstractAiStreamClient<TContext : AiStreamClientHostContext>(
    protected val state: TContext,
    protected val urlOverrideGetter: (() -> String?)? = null,
    protected val toolsSchemaGetter: ((TContext) -> List<OpenAiToolSchema>)? = null,
    protected val systemPromptBuilder: ((TContext, AiReasoningMode) -> String)? = null
) {
    fun getConfig(): MultiProviderClientConfig = state.getClientConfig()

    fun getActiveProvider(): String {
        val active = getConfig().activeProvider?.trim()
        return if (active.isNullOrEmpty()) "lmstudio" else active
    }

    fun getBaseUrl(): String {
        val directOverride = urlOverrideGetter?.invoke()?.trim()
        if (!directOverride.isNullOrEmpty()) {
            return directOverride.trimEnd('/')
        }
        val cfg = getConfig()
        val provider = getActiveProvider()
        val adapter = AiProviderRegistry.getProvider(provider)
        if (adapter != null) {
            adapter.resolveBaseUrl(cfg)?.takeIf { it.isNotBlank() }?.let {
                return it.trimEnd('/')
            }
            adapter.defaultBaseUrl?.let { defaultUrl ->
                val override = cfg.extra["${provider}BaseUrl"]?.asString()?.takeIf { it.isNotBlank() }
                return (override ?: defaultUrl).trimEnd('/')
            }
        }
        val extraUrl = cfg.extra["${provider}BaseUrl"]?.asString()?.takeIf { it.isNotBlank() }
        return (extraUrl ?: cfg.lmStudioUrl ?: "http://localhost:1234")
            .replace(TRAILING_V1_REGEX, "")
            .trimEnd('/')
    }

    fun getApiKey(): String {
        val cfg = getConfig()
        val provider = getActiveProvider()
        val adapter = AiProviderRegistry.getProvider(provider)
        if (adapter != null) {
            adapter.resolveApiKey(cfg)?.let { return it }
        }
        return cfg.extra["${provider}ApiKey"]?.asString()
            ?: cfg.extra["apiKey"]?.asString()
            ?: ""
    }

    fun getModelName(): String {
        val cfg = getConfig()
        val provider = getActiveProvider()
        val adapter = AiProviderRegistry.getProvider(provider)
        if (adapter != null) {
            adapter.resolveModelName(cfg)?.takeIf { it.isNotBlank() }?.let { return it }
            return cfg.extra["${provider}Model"]?.asString()
                ?: cfg.aiModel
                ?: adapter.defaultModel
                ?: "custom-model"
        }
        return cfg.extra["${provider}Model"]?.asString()
            ?: cfg.aiModel
            ?: "local-model"
    }

    fun getProviderDisplayName(): String {
        val provider = getActiveProvider()
        return AiProviderRegistry.getProvider(provider)?.displayName ?: provider.ifBlank { "AI Provider" }
    }

    fun buildSystemPrompt(reasoningMode: AiReasoningMode): String =
        systemPromptBuilder?.invoke(state, reasoningMode)
            ?: "You are a helpful AI Assistant with full tool access. Reasoning mode: ${reasoningMode.wireValue}."

    fun getToolsSchema(): List<OpenAiToolSchema> =
        toolsSchemaGetter?.invoke(state) ?: emptyList()

    fun buildRequestPayload(
        conversationMessages: List<AiChatMessage>,
        reasoningMode: AiReasoningMode
    ): AiStreamRequestPayload = buildRequestPayload(
        conversationMessages = conversationMessages,
        reasoningMode = reasoningMode,
        explicitEffortOverride = null
    )

    fun buildRequestPayload(
        conversationMessages: List<AiChatMessage>,
        reasoningMode: AiReasoningMode,
        explicitEffortOverride: String?
    ): AiStreamRequestPayload {
        val systemMsg = AiChatMessage(
            role = "system",
            content = buildSystemPrompt(reasoningMode)
        )
        val allMessages = listOf(systemMsg) + conversationMessages
        val overrideEffort = explicitEffortOverride?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val isNone = if (overrideEffort != null) {
            overrideEffort == "none"
        } else {
            reasoningMode == AiReasoningMode.NONE
        }
        return if (isNone) {
            AiStreamRequestPayload(
                provider = getActiveProvider(),
                model = getModelName(),
                messages = allMessages,
                tools = getToolsSchema(),
                toolChoice = "auto",
                stream = true,
                temperature = 0.3,
                reasoningEffort = "none",
                maxReasoningTokens = 0
            )
        } else {
            val mappedEffort = overrideEffort
                ?: if (reasoningMode == AiReasoningMode.MAX) "high" else reasoningMode.wireValue
            val level = when (mappedEffort) {
                "low" -> AiReasoningLevel.LOW
                "high", "max", "xhigh" -> AiReasoningLevel.MAX
                else -> when (reasoningMode) {
                    AiReasoningMode.LOW -> AiReasoningLevel.LOW
                    AiReasoningMode.MAX -> AiReasoningLevel.MAX
                    else -> AiReasoningLevel.MEDIUM
                }
            }
            val maxTokens = when (mappedEffort) {
                "low" -> 1024
                "high" -> 4096
                "max", "xhigh" -> 8192
                else -> null
            }
            AiStreamRequestPayload(
                provider = getActiveProvider(),
                model = getModelName(),
                messages = allMessages,
                tools = getToolsSchema(),
                toolChoice = "auto",
                stream = true,
                temperature = 0.4,
                reasoningEffort = mappedEffort,
                reasoningLevel = level,
                maxReasoningTokens = maxTokens
            )
        }
    }

    abstract suspend fun streamChatCompletion(
        messages: List<AiChatMessage>,
        reasoningMode: AiReasoningMode,
        onEvent: suspend (AiStreamEvent) -> Unit,
        signal: KNodeAbortSignal? = null
    )

    open suspend fun streamChatCompletionWithEffort(
        messages: List<AiChatMessage>,
        reasoningMode: AiReasoningMode,
        explicitEffortOverride: String?,
        onEvent: suspend (AiStreamEvent) -> Unit,
        signal: KNodeAbortSignal? = null
    ) {
        streamChatCompletion(messages, reasoningMode, onEvent, signal)
    }

    private companion object {
        val TRAILING_V1_REGEX = Regex("/v1/?$")
    }
}
