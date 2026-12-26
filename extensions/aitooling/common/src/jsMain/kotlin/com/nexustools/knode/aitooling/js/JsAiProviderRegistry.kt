@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.aitooling.js

import com.nexustools.knode.aitooling.catalog.ModelInfo
import com.nexustools.knode.aitooling.config.AppConfig
import com.nexustools.knode.aitooling.js.internal.JsAiBridge
import com.nexustools.knode.aitooling.js.internal.JsAiBridge.jsPromise
import com.nexustools.knode.aitooling.js.internal.toCore
import com.nexustools.knode.aitooling.js.internal.toJs
import com.nexustools.knode.aitooling.providers.AiProviderRegistry
import com.nexustools.knode.aitooling.providers.AiStreamEvent
import com.nexustools.knode.aitooling.providers.AiStreamRequestPayload
import com.nexustools.knode.aitooling.providers.BaseAIProvider
import com.nexustools.knode.aitooling.providers.ChatHistoryItem
import com.nexustools.knode.aitooling.providers.CustomAiServiceAdapter
import com.nexustools.knode.aitooling.providers.MultiProviderClientConfig
import com.nexustools.knode.aitooling.providers.ProviderPromptOptions
import com.nexustools.knode.aitooling.providers.ProviderResponse
import com.nexustools.knode.events.KNodeAbortSignal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic
import kotlin.js.Promise

private class DuckTypedJsProvider(
    private val jsProvider: dynamic
) : BaseAIProvider() {
    override val providerId: String
        get() = (jsProvider.providerId as? String).orEmpty()

    override val model: String
        get() = (jsProvider.model as? String).orEmpty()

    override suspend fun prompt(
        history: List<ChatHistoryItem>,
        userPrompt: String,
        options: ProviderPromptOptions?
    ): ProviderResponse {
        val raw = JsAiBridge.awaitDynamic(
            jsProvider.prompt(
                history.map { it.toJs() }.toTypedArray(),
                userPrompt,
                options?.let {
                    JsProviderPromptOptions(
                        reasoningMode = it.reasoningMode?.toJs(),
                        onReasoningToken = it.onReasoningToken
                    )
                }
            )
        )
        return JsAiBridge.toProviderResponse(raw)
    }

    override suspend fun promptStream(
        history: List<ChatHistoryItem>,
        userPrompt: String,
        onToken: (String) -> Unit,
        options: ProviderPromptOptions?
    ): ProviderResponse {
        val raw = JsAiBridge.awaitDynamic(
            jsProvider.promptStream(
                history.map { it.toJs() }.toTypedArray(),
                userPrompt,
                onToken,
                options?.let {
                    JsProviderPromptOptions(
                        reasoningMode = it.reasoningMode?.toJs(),
                        onReasoningToken = it.onReasoningToken
                    )
                }
            )
        )
        return JsAiBridge.toProviderResponse(raw)
    }
}

private class JsToCoreCustomAdapterBridge(
    val jsAdapter: JsCustomAiServiceAdapter
) : CustomAiServiceAdapter {
    private val dyn = jsAdapter.asDynamic()

    override val providerId: String
        get() = (dyn.providerId as? String).orEmpty()

    override val displayName: String
        get() = (dyn.displayName as? String).orEmpty()

    override val defaultModel: String?
        get() = dyn.defaultModel as? String

    override val defaultBaseUrl: String?
        get() = dyn.defaultBaseUrl as? String

    override val requiresApiKey: Boolean
        get() = (dyn.requiresApiKey as? Boolean) ?: false

    override val supportsBaseUrl: Boolean
        get() = (dyn.supportsBaseUrl as? Boolean) ?: false

    override val fallbackModels: List<ModelInfo>
        get() {
            val raw = dyn.fallbackModels
            if (raw == null || jsTypeOf(raw) == "undefined" || !(js("Array.isArray(raw)") as Boolean)) {
                return emptyList()
            }
            val len = raw.length as Int
            return List(len) { idx -> JsAiBridge.toModelInfo(raw[idx]) }
        }

    override fun createProvider(
        config: AppConfig
    ): BaseAIProvider? {
        if (jsTypeOf(dyn.createProvider) != "function") return null
        val created = dyn.createProvider(config.toJs())
        if (created == null || jsTypeOf(created) == "undefined") return null
        if (created is JsBaseAIProvider) return (created as JsBaseAIProvider).coreDelegate
        if (jsTypeOf(created) == "object" && jsTypeOf(created.prompt) == "function") {
            return DuckTypedJsProvider(created)
        }
        return null
    }

    override suspend fun fetchModels(
        apiKey: String?,
        baseUrl: String?,
        config: MultiProviderClientConfig?
    ): List<ModelInfo>? {
        if (jsTypeOf(dyn.fetchModels) != "function") return null
        val res = JsAiBridge.awaitDynamic(dyn.fetchModels(apiKey, baseUrl, config?.toJs()))
        if (res == null || jsTypeOf(res) == "undefined" || !(js("Array.isArray(res)") as Boolean)) {
            return null
        }
        val len = res.length as Int
        return List(len) { idx -> JsAiBridge.toModelInfo(res[idx]) }
    }

    override suspend fun streamToolChatCompletion(
        payload: AiStreamRequestPayload,
        config: MultiProviderClientConfig,
        onEvent: suspend (AiStreamEvent) -> Unit,
        signal: KNodeAbortSignal?
    ): Boolean {
        if (jsTypeOf(dyn.streamToolChatCompletion) != "function") return false
        val channel = Channel<AiStreamEvent>(Channel.UNLIMITED)
        val consumer = CoroutineScope(coroutineContext).launch {
            for (ev in channel) {
                onEvent(ev)
            }
        }
        val jsOnEvent: (JsAiStreamEvent) -> Unit = { jsEv ->
            channel.trySend(JsAiBridge.toStreamEvent(jsEv))
        }
        return try {
            val res = JsAiBridge.awaitDynamic(
                dyn.streamToolChatCompletion(
                    payload.toJs(),
                    config.toJs(),
                    jsOnEvent,
                    JsAiBridge.toJsAbortSignal(signal)
                )
            )
            (res as? Boolean) ?: false
        } finally {
            channel.close()
            consumer.join()
        }
    }
}

private class CoreToJsCustomAdapterWrapper(
    private val coreAdapter: CustomAiServiceAdapter
) : JsCustomAiServiceAdapter {
    override val providerId: String
        get() = coreAdapter.providerId

    override val displayName: String
        get() = coreAdapter.displayName

    override val defaultModel: String?
        get() = coreAdapter.defaultModel

    override val defaultBaseUrl: String?
        get() = coreAdapter.defaultBaseUrl

    override val requiresApiKey: Boolean
        get() = coreAdapter.requiresApiKey

    override val supportsBaseUrl: Boolean
        get() = coreAdapter.supportsBaseUrl

    override val fallbackModels: Array<JsModelInfo>
        get() = coreAdapter.fallbackModels.map { it.toJs() }.toTypedArray()

    override fun createProvider(
        config: JsAppConfig
    ): JsBaseAIProvider? = coreAdapter.createProvider(config.toCore())?.let {
        JsProviderFactory.wrapCoreProvider(it)
    }

    override fun fetchModels(
        apiKey: String?,
        baseUrl: String?,
        config: JsMultiProviderClientConfig?
    ): Promise<Array<JsModelInfo>?> = jsPromise {
        coreAdapter.fetchModels(apiKey, baseUrl, config?.toCore())?.map { it.toJs() }?.toTypedArray()
    }

    override fun streamToolChatCompletion(
        payload: JsAiStreamRequestPayload,
        config: JsMultiProviderClientConfig,
        onEvent: (JsAiStreamEvent) -> Unit,
        signal: dynamic
    ): Promise<Boolean> = jsPromise {
        coreAdapter.streamToolChatCompletion(
            payload = payload.toCore(),
            config = config.toCore(),
            onEvent = { ev -> onEvent(ev.toJs()) },
            signal = JsAiBridge.toKNodeAbortSignal(signal)
        )
    }
}

@JsExport
@JsName("AiProviderRegistry")
class JsAiProviderRegistry private constructor() {
    companion object {
        init {
            AiProviderRegistry.getAllProviders()
        }

        @JsStatic
        fun registerProvider(adapter: JsCustomAiServiceAdapter) {
            AiProviderRegistry.registerProvider(JsToCoreCustomAdapterBridge(adapter))
        }

        @JsStatic
        fun unregisterProvider(providerId: String): Boolean =
            AiProviderRegistry.unregisterProvider(providerId)

        @JsStatic
        fun getProvider(providerId: String): JsCustomAiServiceAdapter? =
            AiProviderRegistry.getProvider(providerId)?.let(::toJsAdapter)

        @JsStatic
        fun getAllProviders(): Array<JsCustomAiServiceAdapter> =
            AiProviderRegistry.getAllProviders().map(::toJsAdapter).toTypedArray()

        @JsStatic
        fun clearCustomProviders() {
            AiProviderRegistry.clearCustomProviders()
        }

        private fun toJsAdapter(adapter: CustomAiServiceAdapter): JsCustomAiServiceAdapter =
            when (adapter) {
                is JsToCoreCustomAdapterBridge -> adapter.jsAdapter
                else -> CoreToJsCustomAdapterWrapper(adapter)
            }
    }
}
