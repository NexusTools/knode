package com.nexustools.knode.aitooling.providers

import com.nexustools.knode.aitooling.tools.OpenAiToolSchema
import com.nexustools.knode.events.KNodeAbortSignal

/**
 * Abstract parent class for multi-provider streaming AI clients (`lmstudio`, `openai`, `claude`,
 * `gemini`, `gemini-googleone`, `grok`, `custom-openai`, `custom-claude`, and custom adapters).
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
        val customAdapter = AiProviderRegistry.getProvider(provider)
        if (customAdapter?.defaultBaseUrl != null) {
            val override = cfg.extra["${provider}BaseUrl"]?.asString()?.takeIf { it.isNotBlank() }
            return (override ?: customAdapter.defaultBaseUrl!!).trimEnd('/')
        }
        return when (provider) {
            "openai" -> "https://api.openai.com"
            "grok" -> "https://api.x.ai"
            "claude" -> "https://api.anthropic.com"
            "gemini", "gemini-googleone" -> "https://generativelanguage.googleapis.com"
            "custom-openai" -> {
                (cfg.customOpenAiBaseUrl ?: cfg.lmStudioUrl ?: "http://localhost:1234")
                    .replace(TRAILING_V1_REGEX, "")
                    .trimEnd('/')
            }
            "custom-claude" -> {
                (cfg.customClaudeBaseUrl ?: "http://localhost:8080").trimEnd('/')
            }
            else -> {
                (cfg.lmStudioUrl ?: "http://localhost:1234")
                    .replace(TRAILING_V1_REGEX, "")
                    .trimEnd('/')
            }
        }
    }

    fun getApiKey(): String {
        val cfg = getConfig()
        val provider = getActiveProvider()
        val customAdapter = AiProviderRegistry.getProvider(provider)
        if (customAdapter != null) {
            return cfg.extra["${provider}ApiKey"]?.asString()
                ?: cfg.extra["apiKey"]?.asString()
                ?: ""
        }
        return when (provider) {
            "openai" -> cfg.openaiApiKey.orEmpty()
            "claude" -> cfg.claudeApiKey.orEmpty()
            "gemini", "gemini-googleone" -> cfg.geminiApiKey.orEmpty()
            "grok" -> cfg.grokApiKey.orEmpty()
            "custom-openai" -> cfg.customOpenAiApiKey.orEmpty()
            "custom-claude" -> cfg.customClaudeApiKey.orEmpty()
            else -> ""
        }
    }

    fun getModelName(): String {
        val cfg = getConfig()
        val provider = getActiveProvider()
        val customAdapter = AiProviderRegistry.getProvider(provider)
        if (customAdapter != null) {
            return cfg.extra["${provider}Model"]?.asString()
                ?: cfg.aiModel
                ?: customAdapter.defaultModel
                ?: "custom-model"
        }
        return when (provider) {
            "openai" -> cfg.openaiModel ?: cfg.aiModel ?: "gpt-4o"
            "claude" -> cfg.claudeModel ?: cfg.aiModel ?: "claude-3-5-sonnet-20241022"
            "gemini", "gemini-googleone" -> cfg.geminiModel ?: cfg.aiModel ?: "gemini-2.5-flash"
            "grok" -> cfg.grokModel ?: cfg.aiModel ?: "grok-2"
            "custom-openai" -> cfg.customOpenAiModel ?: cfg.aiModel ?: "local-model"
            "custom-claude" -> cfg.customClaudeModel ?: cfg.aiModel ?: "custom-claude"
            else -> cfg.aiModel ?: "local-model"
        }
    }

    fun getProviderDisplayName(): String {
        val provider = getActiveProvider()
        AiProviderRegistry.getProvider(provider)?.let { return it.displayName }
        return when (provider) {
            "openai" -> "OpenAI"
            "claude" -> "Anthropic Claude"
            "gemini" -> "Google Gemini"
            "gemini-googleone" -> "Gemini (Google One OAuth)"
            "grok" -> "xAI Grok"
            "custom-openai" -> "Custom OpenAI"
            "custom-claude" -> "Custom Claude"
            else -> "LM Studio"
        }
    }

    fun buildSystemPrompt(reasoningMode: AiReasoningMode): String =
        systemPromptBuilder?.invoke(state, reasoningMode)
            ?: "You are a helpful AI Assistant with full tool access. Reasoning mode: ${reasoningMode.wireValue}."

    fun getToolsSchema(): List<OpenAiToolSchema> =
        toolsSchemaGetter?.invoke(state) ?: emptyList()

    fun buildRequestPayload(
        conversationMessages: List<AiChatMessage>,
        reasoningMode: AiReasoningMode
    ): AiStreamRequestPayload {
        val systemMsg = AiChatMessage(
            role = "system",
            content = buildSystemPrompt(reasoningMode)
        )
        val allMessages = listOf(systemMsg) + conversationMessages
        return if (reasoningMode == AiReasoningMode.NONE) {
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
            val mappedEffort = if (reasoningMode == AiReasoningMode.MAX) "high" else reasoningMode.wireValue
            val level = when (reasoningMode) {
                AiReasoningMode.LOW -> AiReasoningLevel.LOW
                AiReasoningMode.MEDIUM -> AiReasoningLevel.MEDIUM
                AiReasoningMode.MAX -> AiReasoningLevel.MAX
                AiReasoningMode.NONE -> AiReasoningLevel.MEDIUM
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
                reasoningLevel = level
            )
        }
    }

    abstract suspend fun streamChatCompletion(
        messages: List<AiChatMessage>,
        reasoningMode: AiReasoningMode,
        onEvent: suspend (AiStreamEvent) -> Unit,
        signal: KNodeAbortSignal? = null
    )

    private companion object {
        val TRAILING_V1_REGEX = Regex("/v1/?$")
    }
}
