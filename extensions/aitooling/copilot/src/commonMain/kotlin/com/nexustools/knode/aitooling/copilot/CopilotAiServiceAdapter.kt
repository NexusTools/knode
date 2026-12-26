package com.nexustools.knode.aitooling.copilot

import com.nexustools.knode.aitooling.catalog.ModelInfo
import com.nexustools.knode.aitooling.catalog.ModelThinkingConfig
import com.nexustools.knode.aitooling.config.AppConfig
import com.nexustools.knode.aitooling.providers.AiStreamEvent
import com.nexustools.knode.aitooling.providers.AiStreamRequestPayload
import com.nexustools.knode.aitooling.providers.BaseAIProvider
import com.nexustools.knode.aitooling.providers.CustomAiServiceAdapter
import com.nexustools.knode.aitooling.providers.MultiProviderClientConfig
import com.nexustools.knode.aitooling.providers.OpenAiWire
import com.nexustools.knode.aitooling.providers.SseLineReader
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.nulllogger.NullLogger
import com.nexustools.knode.runtime.KNodeProcess
import kotlinx.coroutines.CancellationException

/**
 * [CustomAiServiceAdapter] implementing the VS Code GitHub Copilot Chat API:
 * - Exchanges GitHub OAuth token for Copilot session tokens via [CopilotSessionTokenManager]
 * - Discovers available models and capabilities from `GET <apiEndpoint>/models`
 * - Streams completions from `POST <apiEndpoint>/chat/completions` with exact VS Code headers,
 *   `X-Initiator: user|agent`, `Copilot-Vision-Request: true`, and single-401 session refresh.
 */
class CopilotAiServiceAdapter(
    private val sharedTokenManager: CopilotSessionTokenManager? = null,
    private val editorVersion: String = CopilotHeaders.DEFAULT_EDITOR_VERSION,
    private val editorPluginVersion: String = CopilotHeaders.DEFAULT_EDITOR_PLUGIN_VERSION
) : CustomAiServiceAdapter {
    private val logger = NullLogger("aitooling", "copilot")

    override val providerId: String = "copilot"
    override val displayName: String = "GitHub Copilot"
    override val defaultModel: String = CopilotProvider.DEFAULT_MODEL
    override val defaultBaseUrl: String = CopilotSessionToken.DEFAULT_API_ENDPOINT
    override val requiresApiKey: Boolean = true
    override val supportsBaseUrl: Boolean = true
    override val fallbackModels: List<ModelInfo> = DEFAULT_FALLBACK_MODELS

    private fun tokenManagerFor(fetchModule: KNodeFetchModule): CopilotSessionTokenManager =
        sharedTokenManager ?: CopilotSessionTokenManager(
            fetchModule = fetchModule,
            editorVersion = editorVersion,
            editorPluginVersion = editorPluginVersion
        )

    private fun resolveEnterpriseHost(config: MultiProviderClientConfig?, baseUrlOverride: String?): String? =
        baseUrlOverride?.trim()?.takeIf { it.isNotEmpty() }
            ?: config?.extra?.get("copilotEnterpriseHost")?.asString()?.trim()?.takeIf { it.isNotEmpty() }

    override fun resolveBaseUrl(config: MultiProviderClientConfig): String =
        resolveEnterpriseHost(config, null) ?: defaultBaseUrl

    override fun resolveApiKey(config: MultiProviderClientConfig): String =
        config.extra["copilotGithubToken"]?.asString()?.takeIf { it.isNotBlank() }
            ?: KNodeProcess.env[ENV_GITHUB_TOKEN]?.takeIf { it.isNotBlank() }
            ?: ""

    override fun resolveModelName(config: MultiProviderClientConfig): String =
        config.extra["copilotModel"]?.asString()?.takeIf { it.isNotBlank() }
            ?: config.aiModel?.takeIf { it.isNotBlank() }
            ?: defaultModel

    override fun createProvider(config: AppConfig, fetchModule: KNodeFetchModule): BaseAIProvider {
        val oauthToken = config.extra["copilotGithubToken"]?.asString()?.takeIf { it.isNotBlank() }
            ?: KNodeProcess.env[ENV_GITHUB_TOKEN].orEmpty()
        val enterprise = config.extra["copilotEnterpriseHost"]?.asString()?.takeIf { it.isNotBlank() }
        val model = config.extra["copilotModel"]?.asString()?.takeIf { it.isNotBlank() } ?: defaultModel
        return CopilotProvider(
            githubOAuthToken = oauthToken,
            model = model,
            enterpriseHost = enterprise,
            customPricing = config.customPricing,
            fetchModule = fetchModule,
            tokenManager = tokenManagerFor(fetchModule)
        )
    }

    override suspend fun fetchModels(
        apiKey: String?,
        baseUrl: String?,
        config: MultiProviderClientConfig?,
        fetchModule: KNodeFetchModule
    ): List<ModelInfo> {
        val oauthToken = apiKey?.takeIf { it.isNotBlank() }
            ?: config?.let { resolveApiKey(it) }?.takeIf { it.isNotBlank() }
            ?: return fallbackModels
        val enterprise = resolveEnterpriseHost(config, baseUrl)
        val mgr = tokenManagerFor(fetchModule)

        var session = mgr.getToken(oauthToken, enterpriseHost = enterprise)
        var res = fetchModelsRequest(session.apiEndpoint, session.token, fetchModule)
        if (res.status == 401) {
            mgr.invalidate(oauthToken, enterpriseHost = enterprise)
            session = mgr.getToken(oauthToken, enterpriseHost = enterprise, forceRefresh = true)
            res = fetchModelsRequest(session.apiEndpoint, session.token, fetchModule)
        }
        if (!res.ok) {
            logger.warn("Failed to fetch Copilot /models: HTTP ${res.status}")
            return fallbackModels
        }
        val data = BinaryObjectCodec.jsonToValue(res.text().await())
        val items = data["data"]?.arrayElements.orEmpty()
        if (items.isEmpty()) return fallbackModels
        val parsed = ArrayList<ModelInfo>()
        for (m in items) {
            parseCopilotModel(m)?.let { parsed.add(it) }
        }
        return if (parsed.isEmpty()) fallbackModels else parsed
    }

    private suspend fun fetchModelsRequest(
        apiEndpoint: String,
        copilotToken: String,
        fetchModule: KNodeFetchModule
    ) = fetchModule.fetch(
        "${apiEndpoint.trim().trimEnd('/')}/models",
        KNodeFetchRequestInit(
            method = "GET",
            headers = CopilotHeaders.buildModelsHeaders(
                copilotToken = copilotToken,
                editorVersion = editorVersion,
                editorPluginVersion = editorPluginVersion
            )
        )
    ).await()

    private fun parseCopilotModel(node: BinaryValue): ModelInfo? {
        val id = node["id"]?.asString().orEmpty()
        if (id.isBlank()) return null
        val displayName = node["name"]?.asString()?.takeIf { it.isNotBlank() } ?: id
        val caps = node["capabilities"]
        val limits = caps?.get("limits")
        val supports = caps?.get("supports")
        val contextWindow = limits?.get("max_context_window_tokens")?.asInt()
            ?: limits?.get("max_prompt_tokens")?.asInt()
            ?: 128000
        val maxOutputTokens = limits?.get("max_output_tokens")?.asInt()
        val supportsVision = supports?.get("vision")?.asBoolean() == true
        val supportsTools = supports?.get("tool_calls")?.asBoolean() == true
        val supportsThinking = supports?.get("adaptive_thinking")?.asBoolean() == true ||
            supports?.get("reasoning_effort")?.asBoolean() == true ||
            id.startsWith("o") || id.contains("thinking")
        val capTags = buildList {
            if (supportsVision) add("vision")
            if (supportsTools) add("tools")
            if (supportsThinking) add("thinking")
        }.joinToString(",")
        return ModelInfo(
            id = id,
            name = displayName,
            contextWindow = contextWindow,
            maxOutputTokens = maxOutputTokens,
            thinking = if (supportsThinking) {
                ModelThinkingConfig(
                    parameterName = "reasoning_effort",
                    supportedValues = listOf("low", "medium", "high"),
                    default = "medium"
                )
            } else {
                null
            },
            description = "GitHub Copilot model ($id)${if (capTags.isNotEmpty()) " [$capTags]" else ""}",
            parameters = capTags.ifEmpty { null }
        )
    }

    override suspend fun streamToolChatCompletion(
        payload: AiStreamRequestPayload,
        config: MultiProviderClientConfig,
        onEvent: suspend (AiStreamEvent) -> Unit,
        signal: KNodeAbortSignal?,
        fetchModule: KNodeFetchModule
    ): Boolean {
        if (signal?.aborted == true) return true
        val oauthToken = resolveApiKey(config)
        if (oauthToken.isBlank()) {
            onEvent(AiStreamEvent.Error("GitHub OAuth token missing for Copilot"))
            return true
        }
        val enterprise = resolveEnterpriseHost(config, null)
        val mgr = tokenManagerFor(fetchModule)
        val bodyJson = OpenAiWire.buildStreamRequestJson(payload)
        val isAgent = CopilotHeaders.isAgentInitiator(payload, config)
        val hasVision = CopilotHeaders.hasVisionContent(payload.messages)

        try {
            var session = mgr.getToken(oauthToken, enterpriseHost = enterprise, signal = signal)
            var response = postStreamChat(session.apiEndpoint, session.token, bodyJson, isAgent, hasVision, signal, fetchModule)
            if (response.status == 401) {
                mgr.invalidate(oauthToken, enterpriseHost = enterprise)
                session = mgr.getToken(oauthToken, enterpriseHost = enterprise, forceRefresh = true, signal = signal)
                response = postStreamChat(session.apiEndpoint, session.token, bodyJson, isAgent, hasVision, signal, fetchModule)
            }
            if (!response.ok) {
                val errBody = SseLineReader.readErrorBody(response)
                val suffix = if (errBody.isNotEmpty()) ": ${errBody.take(160)}" else ""
                onEvent(AiStreamEvent.Error("$displayName returned HTTP ${response.status}$suffix"))
                return true
            }
            var sentDone = false
            SseLineReader.streamLines(response, signal) { rawLine ->
                val trimmed = rawLine.trim()
                if (trimmed.isEmpty() || trimmed.startsWith(":") || !trimmed.startsWith("data:")) return@streamLines true
                val dataStr = trimmed.removePrefix("data:").trim()
                if (dataStr == "[DONE]") {
                    sentDone = true
                    onEvent(AiStreamEvent.Done)
                    return@streamLines false
                }
                if (dataStr.isEmpty()) return@streamLines true
                val parsed = try {
                    OpenAiWire.parseSseJson(dataStr)
                } catch (err: Throwable) {
                    if (err is CancellationException || err is Error) throw err
                    sentDone = true
                    onEvent(AiStreamEvent.Error("Malformed SSE JSON from $displayName: ${err.message}"))
                    return@streamLines false
                }
                if (parsed.errorMessage != null) {
                    sentDone = true
                    onEvent(AiStreamEvent.Error("$displayName error: ${parsed.errorMessage}"))
                    return@streamLines false
                }
                parsed.event?.let { onEvent(it) }
                true
            }
            if (!sentDone && signal?.aborted != true) onEvent(AiStreamEvent.Done)
        } catch (err: Throwable) {
            if (err is CancellationException || err is Error) throw err
            if (signal?.aborted != true) {
                onEvent(AiStreamEvent.Error("GitHub Copilot request failed (${err.message})."))
            }
        }
        return true
    }

    private suspend fun postStreamChat(
        apiEndpoint: String,
        copilotToken: String,
        bodyJson: String,
        isAgent: Boolean,
        hasVision: Boolean,
        signal: KNodeAbortSignal?,
        fetchModule: KNodeFetchModule
    ) = fetchModule.fetch(
        "${apiEndpoint.trim().trimEnd('/')}/chat/completions",
        KNodeFetchRequestInit(
            method = "POST",
            headers = CopilotHeaders.buildChatHeaders(
                copilotToken = copilotToken,
                isAgentInitiator = isAgent,
                hasVisionContent = hasVision,
                stream = true,
                editorVersion = editorVersion,
                editorPluginVersion = editorPluginVersion
            ),
            body = KNodeBuffer.from(bodyJson),
            signal = signal
        )
    ).await()

    companion object {
        const val ENV_GITHUB_TOKEN: String = "GITHUB_COPILOT_TOKEN"

        val DEFAULT_FALLBACK_MODELS: List<ModelInfo> = listOf(
            ModelInfo(
                id = "gpt-4.1",
                name = "GPT-4.1 (Copilot)",
                contextWindow = 128000,
                maxOutputTokens = 16384,
                description = "GitHub Copilot default workspace chat model.",
                parameters = "vision,tools"
            ),
            ModelInfo(
                id = "gpt-4o",
                name = "GPT-4o (Copilot)",
                contextWindow = 128000,
                maxOutputTokens = 16384,
                description = "GitHub Copilot multimodal model.",
                parameters = "vision,tools"
            ),
            ModelInfo(
                id = "claude-sonnet-4",
                name = "Claude Sonnet 4 (Copilot)",
                contextWindow = 200000,
                maxOutputTokens = 16384,
                thinking = ModelThinkingConfig(
                    parameterName = "reasoning_effort",
                    supportedValues = listOf("low", "medium", "high"),
                    default = "medium"
                ),
                description = "Anthropic Claude Sonnet 4 routed via GitHub Copilot.",
                parameters = "vision,tools,thinking"
            ),
            ModelInfo(
                id = "o3-mini",
                name = "o3-mini (Copilot)",
                contextWindow = 200000,
                maxOutputTokens = 100000,
                thinking = ModelThinkingConfig(
                    parameterName = "reasoning_effort",
                    supportedValues = listOf("low", "medium", "high"),
                    default = "medium"
                ),
                description = "OpenAI reasoning model routed via GitHub Copilot.",
                parameters = "tools,thinking"
            )
        )
    }
}
