@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.aitooling.js

import com.nexustools.knode.aitooling.js.internal.JsAiBridge
import com.nexustools.knode.aitooling.js.internal.JsAiBridge.jsPromise
import com.nexustools.knode.aitooling.js.internal.toCore
import com.nexustools.knode.aitooling.js.internal.toJs
import com.nexustools.knode.aitooling.providers.AiStreamClientHostContext
import com.nexustools.knode.aitooling.providers.AiStreamEvent
import com.nexustools.knode.aitooling.providers.LmStudioAiClient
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

@JsExport
@JsName("LmStudioAiClient")
class JsLmStudioAiClient(
    state: JsAiStreamClientHostContext,
    urlOverrideGetter: (() -> String?)? = null,
    toolsSchemaGetter: ((JsAiStreamClientHostContext) -> Array<JsOpenAiToolSchema>)? = null,
    systemPromptBuilder: ((JsAiStreamClientHostContext, JsAiReasoningMode) -> String)? = null
) : JsAbstractAiStreamClient(state, urlOverrideGetter, toolsSchemaGetter, systemPromptBuilder) {
    private val delegate: LmStudioAiClient<AiStreamClientHostContext> = LmStudioAiClient(
        state = adaptHostContext(state),
        urlOverrideGetter = urlOverrideGetter,
        toolsSchemaGetter = toolsSchemaGetter?.let { getter ->
            { _ -> getter(state).map { it.toCore() } }
        },
        systemPromptBuilder = systemPromptBuilder?.let { builder ->
            { _, mode -> builder(state, mode.toJs()) }
        }
    )

    @JsExport.Ignore
    override val coreDelegate: LmStudioAiClient<AiStreamClientHostContext>
        get() = delegate

    fun fetchAvailableModels(): Promise<Array<String>> = jsPromise {
        delegate.fetchAvailableModels().toTypedArray()
    }

    override fun streamChatCompletion(
        messages: Array<JsAiChatMessage>,
        reasoningMode: JsAiReasoningMode,
        onEvent: (JsAiStreamEvent) -> Unit,
        signal: dynamic
    ): Promise<Unit> = jsPromise {
        delegate.streamChatCompletion(
            messages = messages.map { it.toCore() },
            reasoningMode = reasoningMode.toCore(),
            onEvent = { ev -> onEvent(ev.toJs()) },
            signal = JsAiBridge.toKNodeAbortSignal(signal)
        )
    }

    companion object {
        private var jsHandlerRef: ((
            payload: JsAiStreamRequestPayload,
            baseUrl: String,
            onEvent: (JsAiStreamEvent) -> Unit,
            signal: dynamic
        ) -> dynamic)? = null

        @JsStatic
        var customStreamHandler: ((
            payload: JsAiStreamRequestPayload,
            baseUrl: String,
            onEvent: (JsAiStreamEvent) -> Unit,
            signal: dynamic
        ) -> dynamic)?
            get() = jsHandlerRef
            set(value) {
                jsHandlerRef = value
                if (value == null) {
                    LmStudioAiClient.customStreamHandler = null
                } else {
                    LmStudioAiClient.customStreamHandler = { payload, baseUrl, onEvent, signal ->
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
                            val result = value(
                                payload.toJs(),
                                baseUrl,
                                jsOnEvent,
                                JsAiBridge.toJsAbortSignal(signal)
                            )
                            JsAiBridge.awaitDynamic(result)
                        } finally {
                            channel.close()
                            consumer.join()
                        }
                    }
                }
            }

        @JsStatic
        var lastRequestPayload: JsAiStreamRequestPayload?
            get() = LmStudioAiClient.lastRequestPayload?.toJs()
            set(value) {
                LmStudioAiClient.lastRequestPayload = value?.toCore()
            }

        @JsStatic
        var lastRequestUrl: String?
            get() = LmStudioAiClient.lastRequestUrl
            set(value) {
                LmStudioAiClient.lastRequestUrl = value
            }
    }
}
