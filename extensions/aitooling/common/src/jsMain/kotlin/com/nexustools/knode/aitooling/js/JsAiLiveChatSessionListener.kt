@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("AiLiveChatSessionListener")
interface JsAiLiveChatSessionListener {
    fun onUserMessage(text: String, reasoningMode: String) {}
    fun onReasoningUpdated(thinkingText: String, reasoningMode: String, isFinished: Boolean) {}
    fun onAssistantTextUpdated(visibleReplyText: String, rawText: String) {}
    fun onToolStarted(toolCallId: String, toolName: String) {}
    fun onToolUpdated(
        toolCallId: String,
        toolName: String,
        liveLabel: String,
        partialArgs: dynamic,
        rawArgs: String
    ) {}
    fun onToolCompleted(
        toolCallId: String,
        toolName: String,
        args: dynamic,
        result: dynamic,
        completedLabel: String,
        previewBase64: String?
    ) {}
    fun onToolFailed(toolCallId: String, toolName: String, errorMessage: String) {}
    fun onError(providerDisplayName: String, message: String) {}
    fun onStatusChanged(status: String) {}
    fun onStreamingChanged(isStreaming: Boolean) {}
    fun onCleared() {}
}
