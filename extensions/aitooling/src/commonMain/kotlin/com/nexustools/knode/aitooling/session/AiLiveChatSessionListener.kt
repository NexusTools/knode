package com.nexustools.knode.aitooling.session

import com.nexustools.knode.codecs.BinaryValue

/**
 * Typed listener callbacks emitted by [AiLiveChatSession] for UI rendering without DOM dependencies.
 */
interface AiLiveChatSessionListener {
    fun onUserMessage(text: String, reasoningMode: String) {}
    fun onReasoningUpdated(thinkingText: String, reasoningMode: String, isFinished: Boolean) {}
    fun onAssistantTextUpdated(visibleReplyText: String, rawText: String) {}
    fun onToolStarted(toolCallId: String, toolName: String) {}
    fun onToolUpdated(
        toolCallId: String,
        toolName: String,
        liveLabel: String,
        partialArgs: BinaryValue,
        rawArgs: String
    ) {}
    fun onToolCompleted(
        toolCallId: String,
        toolName: String,
        args: BinaryValue,
        result: Any?,
        completedLabel: String,
        previewBase64: String?
    ) {}
    fun onToolFailed(toolCallId: String, toolName: String, errorMessage: String) {}
    fun onError(providerDisplayName: String, message: String) {}
    fun onStatusChanged(status: String) {}
    fun onStreamingChanged(isStreaming: Boolean) {}
    fun onCleared() {}
}
