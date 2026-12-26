@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import com.nexustools.knode.aitooling.config.ConfigManager
import com.nexustools.knode.aitooling.js.internal.JsAiBridge
import com.nexustools.knode.aitooling.js.internal.toCore
import com.nexustools.knode.aitooling.js.internal.toJs
import com.nexustools.knode.aitooling.providers.AbstractAiStreamClient
import com.nexustools.knode.aitooling.providers.AiChatMessage
import com.nexustools.knode.aitooling.providers.AiReasoningMode
import com.nexustools.knode.aitooling.providers.AiStreamClientHostContext
import com.nexustools.knode.aitooling.providers.AiStreamEvent
import com.nexustools.knode.aitooling.providers.MultiProviderClientConfig
import com.nexustools.knode.events.KNodeAbortSignal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext
import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.Promise

internal fun adaptHostContext(state: JsAiStreamClientHostContext): AiStreamClientHostContext =
    object : AiStreamClientHostContext {
        private val dyn = state.asDynamic()

        override val configManager: ConfigManager?
            get() = if (dyn.configManager is JsConfigManager) (dyn.configManager as JsConfigManager).delegate else null

        override fun getClientConfig(): MultiProviderClientConfig {
            if (jsTypeOf(dyn.getClientConfig) == "function") {
                val res = dyn.getClientConfig()
                if (res is JsMultiProviderClientConfig) return (res as JsMultiProviderClientConfig).toCore()
                if (res != null && jsTypeOf(res) == "object") {
                    return MultiProviderClientConfig(
                        activeProvider = res.activeProvider as? String,
                        lmStudioUrl = res.lmStudioUrl as? String,
                        aiModel = res.aiModel as? String,
                        openaiApiKey = res.openaiApiKey as? String,
                        openaiModel = res.openaiModel as? String,
                        claudeApiKey = res.claudeApiKey as? String,
                        claudeModel = res.claudeModel as? String,
                        geminiApiKey = res.geminiApiKey as? String,
                        geminiModel = res.geminiModel as? String,
                        grokApiKey = res.grokApiKey as? String,
                        grokModel = res.grokModel as? String,
                        customOpenAiBaseUrl = res.customOpenAiBaseUrl as? String,
                        customOpenAiApiKey = res.customOpenAiApiKey as? String,
                        customOpenAiModel = res.customOpenAiModel as? String,
                        customClaudeBaseUrl = res.customClaudeBaseUrl as? String,
                        customClaudeApiKey = res.customClaudeApiKey as? String,
                        customClaudeModel = res.customClaudeModel as? String,
                        extra = JsAiBridge.toBinaryValueMap(res.extra)
                    )
                }
            }
            return configManager?.getConfig()?.let { MultiProviderClientConfig.fromAppConfig(it) }
                ?: MultiProviderClientConfig()
        }
    }

@JsExport
@JsName("AbstractAiStreamClient")
abstract class JsAbstractAiStreamClient(
    protected val state: JsAiStreamClientHostContext,
    protected val urlOverrideGetter: (() -> String?)? = null,
    protected val toolsSchemaGetter: ((JsAiStreamClientHostContext) -> Array<JsOpenAiToolSchema>)? = null,
    protected val systemPromptBuilder: ((JsAiStreamClientHostContext, JsAiReasoningMode) -> String)? = null
) {
    private val bridgedCore: AbstractAiStreamClient<AiStreamClientHostContext> by lazy {
        val coreCtx = adaptHostContext(state)
        object : AbstractAiStreamClient<AiStreamClientHostContext>(
            state = coreCtx,
            urlOverrideGetter = urlOverrideGetter,
            toolsSchemaGetter = toolsSchemaGetter?.let { getter ->
                { _ -> getter(state).map { it.toCore() } }
            },
            systemPromptBuilder = systemPromptBuilder?.let { builder ->
                { _, mode -> builder(state, mode.toJs()) }
            }
        ) {
            override suspend fun streamChatCompletion(
                messages: List<AiChatMessage>,
                reasoningMode: AiReasoningMode,
                onEvent: suspend (AiStreamEvent) -> Unit,
                signal: KNodeAbortSignal?
            ) {
                val channel = Channel<AiStreamEvent>(Channel.UNLIMITED)
                val consumer = CoroutineScope(coroutineContext).launch {
                    for (ev in channel) {
                        onEvent(ev)
                    }
                }
                val jsOnEvent: (JsAiStreamEvent) -> Unit = { jsEv ->
                    channel.trySend(JsAiBridge.toStreamEvent(jsEv))
                }
                try {
                    val promise = this@JsAbstractAiStreamClient.streamChatCompletion(
                        messages = messages.map { it.toJs() }.toTypedArray(),
                        reasoningMode = reasoningMode.toJs(),
                        onEvent = jsOnEvent,
                        signal = JsAiBridge.toJsAbortSignal(signal)
                    )
                    JsAiBridge.awaitDynamic(promise)
                } finally {
                    channel.close()
                    consumer.join()
                }
            }
        }
    }

    @JsExport.Ignore
    internal open val coreDelegate: AbstractAiStreamClient<*>
        get() = bridgedCore

    fun getConfig(): JsMultiProviderClientConfig = coreDelegate.getConfig().toJs()

    fun getActiveProvider(): String = coreDelegate.getActiveProvider()

    fun getBaseUrl(): String = coreDelegate.getBaseUrl()

    fun getApiKey(): String = coreDelegate.getApiKey()

    fun getModelName(): String = coreDelegate.getModelName()

    fun getProviderDisplayName(): String = coreDelegate.getProviderDisplayName()

    fun buildSystemPrompt(reasoningMode: JsAiReasoningMode): String =
        coreDelegate.buildSystemPrompt(reasoningMode.toCore())

    fun getToolsSchema(): Array<JsOpenAiToolSchema> =
        coreDelegate.getToolsSchema().map { it.toJs() }.toTypedArray()

    fun buildRequestPayload(
        conversationMessages: Array<JsAiChatMessage>,
        reasoningMode: JsAiReasoningMode
    ): JsAiStreamRequestPayload = coreDelegate.buildRequestPayload(
        conversationMessages = conversationMessages.map { it.toCore() },
        reasoningMode = reasoningMode.toCore()
    ).toJs()

    abstract fun streamChatCompletion(
        messages: Array<JsAiChatMessage>,
        reasoningMode: JsAiReasoningMode,
        onEvent: (JsAiStreamEvent) -> Unit,
        signal: dynamic = null
    ): Promise<Unit>
}
