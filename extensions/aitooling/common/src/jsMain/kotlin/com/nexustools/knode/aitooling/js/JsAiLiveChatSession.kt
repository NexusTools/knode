@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.aitooling.js

import com.nexustools.knode.aitooling.js.internal.JsAiBridge.jsPromise
import com.nexustools.knode.aitooling.js.internal.toCore
import com.nexustools.knode.aitooling.js.internal.toJs
import com.nexustools.knode.aitooling.session.AiLiveChatSession
import com.nexustools.knode.aitooling.session.AiLiveChatSessionListener
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.codecs.js.JsBinaryValueCodec
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic
import kotlin.js.Promise

@JsExport
@JsName("AiLiveChatSession")
class JsAiLiveChatSession(
    val state: dynamic,
    val aiClient: JsAbstractAiStreamClient,
    val toolRegistry: JsContextualToolRegistry,
    defaultReasoningLevel: JsAiReasoningLevel = JsAiReasoningLevel.MEDIUM,
    listener: JsAiLiveChatSessionListener? = null,
    val onAfterToolExecuted: ((toolName: String, args: dynamic, result: dynamic) -> Unit)? = null
) {
    private var jsListenerRef: JsAiLiveChatSessionListener? = listener

    private val delegate: AiLiveChatSession<Any?> = AiLiveChatSession(
        state = wrapPlanGateState(state),
        aiClient = aiClient.coreDelegate,
        toolRegistry = toolRegistry.delegate,
        defaultReasoningLevel = defaultReasoningLevel.toCore(),
        listener = listener?.let(::adaptListener),
        onAfterToolExecuted = onAfterToolExecuted?.let { cb ->
            { toolName, args, result ->
                cb(toolName, JsBinaryValueCodec.fromBinaryValue(args), toJsToolResult(result))
            }
        }
    )

    var listener: JsAiLiveChatSessionListener?
        get() = jsListenerRef
        set(value) {
            jsListenerRef = value
            delegate.listener = value?.let(::adaptListener)
        }

    val messages: Array<JsAiChatMessage>
        get() = delegate.messages.map { it.toJs() }.toTypedArray()

    var selectedReasoningLevel: JsAiReasoningLevel
        get() = delegate.selectedReasoningLevel.toJs()
        set(value) {
            delegate.selectedReasoningLevel = value.toCore()
        }

    val lastUsedReasoningMode: JsAiReasoningMode
        get() = delegate.lastUsedReasoningMode.toJs()

    val isStreaming: Boolean
        get() = delegate.isStreaming

    fun getConnectionBadgeText(): String = delegate.getConnectionBadgeText()

    fun selectReasoningLevel(level: JsAiReasoningLevel) {
        delegate.selectReasoningLevel(level.toCore())
    }

    fun clearConversation() {
        delegate.clearConversation()
    }

    fun abortActiveStream() {
        delegate.abortActiveStream()
    }

    fun sendMessage(
        reasoningMode: JsAiReasoningMode = JsAiReasoningMode.NONE,
        text: String
    ): Promise<Unit> = jsPromise {
        delegate.sendMessage(reasoningMode.toCore(), text)
    }

    companion object {
        @JsStatic
        val MAX_TOOL_LOOP_DEPTH: Int = AiLiveChatSession.MAX_TOOL_LOOP_DEPTH

        private fun adaptListener(jsListener: JsAiLiveChatSessionListener): AiLiveChatSessionListener {
            val d = jsListener.asDynamic()
            return object : AiLiveChatSessionListener {
                override fun onUserMessage(text: String, reasoningMode: String) {
                    if (jsTypeOf(d.onUserMessage) == "function") d.onUserMessage(text, reasoningMode)
                }

                override fun onReasoningUpdated(thinkingText: String, reasoningMode: String, isFinished: Boolean) {
                    if (jsTypeOf(d.onReasoningUpdated) == "function") d.onReasoningUpdated(thinkingText, reasoningMode, isFinished)
                }

                override fun onAssistantTextUpdated(visibleReplyText: String, rawText: String) {
                    if (jsTypeOf(d.onAssistantTextUpdated) == "function") d.onAssistantTextUpdated(visibleReplyText, rawText)
                }

                override fun onToolStarted(toolCallId: String, toolName: String) {
                    if (jsTypeOf(d.onToolStarted) == "function") d.onToolStarted(toolCallId, toolName)
                }

                override fun onToolUpdated(
                    toolCallId: String,
                    toolName: String,
                    liveLabel: String,
                    partialArgs: BinaryValue,
                    rawArgs: String
                ) {
                    if (jsTypeOf(d.onToolUpdated) == "function") {
                        d.onToolUpdated(
                            toolCallId,
                            toolName,
                            liveLabel,
                            JsBinaryValueCodec.fromBinaryValue(partialArgs),
                            rawArgs
                        )
                    }
                }

                override fun onToolCompleted(
                    toolCallId: String,
                    toolName: String,
                    args: BinaryValue,
                    result: Any?,
                    completedLabel: String,
                    previewBase64: String?
                ) {
                    if (jsTypeOf(d.onToolCompleted) == "function") {
                        d.onToolCompleted(
                            toolCallId,
                            toolName,
                            JsBinaryValueCodec.fromBinaryValue(args),
                            toJsToolResult(result),
                            completedLabel,
                            previewBase64
                        )
                    }
                }

                override fun onToolFailed(toolCallId: String, toolName: String, errorMessage: String) {
                    if (jsTypeOf(d.onToolFailed) == "function") d.onToolFailed(toolCallId, toolName, errorMessage)
                }

                override fun onError(providerDisplayName: String, message: String) {
                    if (jsTypeOf(d.onError) == "function") d.onError(providerDisplayName, message)
                }

                override fun onStatusChanged(status: String) {
                    if (jsTypeOf(d.onStatusChanged) == "function") d.onStatusChanged(status)
                }

                override fun onStreamingChanged(isStreaming: Boolean) {
                    if (jsTypeOf(d.onStreamingChanged) == "function") d.onStreamingChanged(isStreaming)
                }

                override fun onCleared() {
                    if (jsTypeOf(d.onCleared) == "function") d.onCleared()
                }
            }
        }
    }
}
