package com.nexustools.knode.aitooling.session

import com.nexustools.knode.aitooling.parser.extractLiveThinkingAndReply
import com.nexustools.knode.aitooling.parser.parsePartialJson
import com.nexustools.knode.aitooling.providers.AbstractAiStreamClient
import com.nexustools.knode.aitooling.providers.AiChatMessage
import com.nexustools.knode.aitooling.providers.AiProviderRegistry
import com.nexustools.knode.aitooling.providers.AiReasoningLevel
import com.nexustools.knode.aitooling.providers.AiReasoningMode
import com.nexustools.knode.aitooling.providers.AiStreamEvent
import com.nexustools.knode.aitooling.providers.AiToolCallEntry
import com.nexustools.knode.aitooling.providers.AiToolCallFunction
import com.nexustools.knode.aitooling.providers.ChatImageAttachment
import com.nexustools.knode.aitooling.tools.AiToolResult
import com.nexustools.knode.aitooling.tools.ContextualToolRegistry
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.events.KNodeAbortController
import kotlinx.coroutines.CancellationException

/**
 * Headless multi-turn live chat session orchestrating streaming LLM completions, partial-JSON
 * tool-call previews, `<think>` / reasoning extraction, tool execution, and abort control.
 */
class AiLiveChatSession<TContext>(
    val state: TContext,
    val aiClient: AbstractAiStreamClient<*>,
    val toolRegistry: ContextualToolRegistry<TContext>,
    defaultReasoningLevel: AiReasoningLevel = AiReasoningLevel.MEDIUM,
    var listener: AiLiveChatSessionListener? = null,
    val onAfterToolExecuted: ((toolName: String, args: BinaryValue, result: Any?) -> Unit)? = null,
    val maxToolLoopDepth: Int = DEFAULT_MAX_TOOL_LOOP_DEPTH,
    val maxRetainedImageTurns: Int = 3
) {
    private class StreamingToolCallEntry(
        val index: Int,
        var id: String,
        var name: String = "",
        val argumentsBuilder: StringBuilder = StringBuilder()
    )

    val messages: MutableList<AiChatMessage> = mutableListOf()
    var selectedReasoningLevel: AiReasoningLevel = defaultReasoningLevel
    var lastUsedReasoningMode: AiReasoningMode = AiReasoningMode.NONE
        private set
    var isStreaming: Boolean = false
        private set

    private var activeAbortController: KNodeAbortController? = null
    private var toolSeq = 0

    fun getConnectionBadgeText(): String {
        val provider = aiClient.getActiveProvider()
        val providerName = aiClient.getProviderDisplayName()
        val toolCount = toolRegistry.getAllAiTools().size.let { aiCount ->
            if (aiCount > 0) aiCount else toolRegistry.getAllTools().size
        }
        val supportsBaseUrl = AiProviderRegistry.getProvider(provider)?.supportsBaseUrl == true
        return if (supportsBaseUrl) {
            "🔌 $providerName (${aiClient.getBaseUrl()}) • $toolCount Tools Ready"
        } else {
            "🔌 $providerName (${aiClient.getModelName()}) • $toolCount Tools Ready"
        }
    }

    fun selectReasoningLevel(level: AiReasoningLevel) {
        selectedReasoningLevel = level
    }

    fun clearConversation() {
        abortActiveStream()
        messages.clear()
        listener?.onCleared()
        listener?.onStatusChanged("Cleared AI Assistant conversation.")
    }

    fun abortActiveStream() {
        activeAbortController?.abort()
        activeAbortController = null
        setStreamingState(false)
    }

    suspend fun sendMessage(
        reasoningMode: AiReasoningMode = AiReasoningMode.NONE,
        text: String,
        images: List<ChatImageAttachment> = emptyList()
    ) {
        val cleaned = text.trim()
        if ((cleaned.isEmpty() && images.isEmpty()) || isStreaming) return

        lastUsedReasoningMode = reasoningMode
        listener?.onUserMessage(cleaned, reasoningMode.wireValue)
        messages.add(AiChatMessage(role = "user", content = cleaned, images = images))

        val controller = KNodeAbortController()
        activeAbortController = controller
        setStreamingState(true)

        try {
            runStreamTurn(reasoningMode, depth = 0, controller = controller)
        } finally {
            activeAbortController = null
            setStreamingState(false)
        }
    }

    private suspend fun runStreamTurn(
        reasoningMode: AiReasoningMode,
        depth: Int,
        controller: KNodeAbortController
    ) {
        if (depth > maxToolLoopDepth || controller.signal.aborted) return

        val accumulatedText = StringBuilder()
        val accumulatedReasoning = StringBuilder()
        val toolCallsMap = LinkedHashMap<Int, StreamingToolCallEntry>()
        var streamError: String? = null

        aiClient.streamChatCompletion(
            messages = pruneOldImages(messages, maxRetainedImageTurns),
            reasoningMode = reasoningMode,
            signal = controller.signal,
            onEvent = { event ->
                when (event) {
                    is AiStreamEvent.Error -> {
                        streamError = event.message
                    }
                    is AiStreamEvent.Done -> Unit
                    is AiStreamEvent.Delta -> {
                        event.reasoningContent?.takeIf { it.isNotEmpty() }?.let { rDelta ->
                            accumulatedReasoning.append(rDelta)
                            listener?.onReasoningUpdated(
                                thinkingText = accumulatedReasoning.toString(),
                                reasoningMode = reasoningMode.wireValue,
                                isFinished = false
                            )
                        }

                        for (tc in event.toolCalls) {
                            val idx = tc.index
                            val entry = toolCallsMap.getOrPut(idx) {
                                toolSeq++
                                val callId = tc.id?.takeIf { it.isNotBlank() } ?: "call_${idx}_$toolSeq"
                                val initialName = tc.function?.name.orEmpty()
                                StreamingToolCallEntry(index = idx, id = callId, name = initialName).also {
                                    listener?.onToolStarted(callId, initialName)
                                }
                            }
                            tc.id?.takeIf { it.isNotBlank() }?.let { entry.id = it }
                            tc.function?.name?.takeIf { it.isNotEmpty() }?.let { fnName ->
                                if (entry.name.isEmpty()) {
                                    entry.name = fnName
                                } else if (entry.name != fnName) {
                                    entry.name += fnName
                                }
                            }
                            tc.function?.arguments?.takeIf { it.isNotEmpty() }?.let { argsChunk ->
                                entry.argumentsBuilder.append(argsChunk)
                            }
                            val rawArgs = entry.argumentsBuilder.toString()
                            val partialArgs = parsePartialJson(rawArgs)
                            val liveLabel = toolRegistry.getLiveToolStatusLabel(entry.name, partialArgs, rawArgs)
                            listener?.onToolUpdated(
                                toolCallId = entry.id,
                                toolName = entry.name,
                                liveLabel = liveLabel,
                                partialArgs = partialArgs,
                                rawArgs = rawArgs
                            )
                        }

                        event.content?.takeIf { it.isNotEmpty() }?.let { contentDelta ->
                            accumulatedText.append(contentDelta)
                            val split = extractLiveThinkingAndReply(
                                rawAccumulatedContent = accumulatedText.toString(),
                                explicitReasoningAccumulated = accumulatedReasoning.toString()
                            )
                            if (split.thinkingText.isNotEmpty()) {
                                listener?.onReasoningUpdated(
                                    thinkingText = split.thinkingText,
                                    reasoningMode = reasoningMode.wireValue,
                                    isFinished = !split.isThinkingOpen && split.visibleReplyText.isNotEmpty()
                                )
                            }
                            if (split.visibleReplyText.isNotEmpty()) {
                                listener?.onAssistantTextUpdated(
                                    visibleReplyText = split.visibleReplyText,
                                    rawText = accumulatedText.toString()
                                )
                            }
                        }
                    }
                }
            }
        )

        if (controller.signal.aborted) return

        val err = streamError
        if (err != null) {
            listener?.onError(aiClient.getProviderDisplayName(), err)
            return
        }

        if (toolCallsMap.isNotEmpty()) {
            if (accumulatedReasoning.isNotBlank()) {
                listener?.onReasoningUpdated(
                    thinkingText = accumulatedReasoning.toString().trim(),
                    reasoningMode = reasoningMode.wireValue,
                    isFinished = true
                )
            }

            val ordered = toolCallsMap.values.sortedBy { it.index }
            val assistantToolCalls = ordered.map { entry ->
                AiToolCallEntry(
                    id = entry.id.ifBlank { "call_${entry.name}_${++toolSeq}" },
                    type = "function",
                    function = AiToolCallFunction(
                        name = entry.name,
                        arguments = entry.argumentsBuilder.toString().ifBlank { "{}" }
                    )
                )
            }
            messages.add(
                AiChatMessage(
                    role = "assistant",
                    content = accumulatedText.toString().takeIf { it.isNotEmpty() },
                    toolCalls = assistantToolCalls
                )
            )

            for (entry in ordered) {
                val rawArgs = entry.argumentsBuilder.toString()
                val parsedArgs = parsePartialJson(rawArgs)
                var llmPayloadJson: String
                var toolImages: List<ChatImageAttachment> = emptyList()

                try {
                    val result = toolRegistry.executeTool(entry.name, state, parsedArgs)
                    onAfterToolExecuted?.invoke(entry.name, parsedArgs, result)

                    val doneLabel = toolRegistry.getCompletedToolStatusLabel(entry.name, parsedArgs, result)
                    if (result is AiToolResult) {
                        toolImages = result.images
                        val previewBase64 = result.previewBase64?.takeIf { it.isNotBlank() }
                            ?: result.images.firstOrNull()?.base64Data?.takeIf { it.isNotBlank() }
                        listener?.onToolCompleted(
                            toolCallId = entry.id,
                            toolName = entry.name,
                            args = parsedArgs,
                            result = result,
                            completedLabel = doneLabel,
                            previewBase64 = previewBase64
                        )
                        llmPayloadJson = result.text
                    } else {
                        val previewBase64 = extractPreviewBase64(result)
                        listener?.onToolCompleted(
                            toolCallId = entry.id,
                            toolName = entry.name,
                            args = parsedArgs,
                            result = result,
                            completedLabel = doneLabel,
                            previewBase64 = previewBase64
                        )

                        val sanitizedResult = omitPreviewBase64(result)
                        llmPayloadJson = when (sanitizedResult) {
                            null -> "null"
                            is BinaryValue -> BinaryObjectCodec.valueToJson(sanitizedResult)
                            is String -> BinaryObjectCodec.encodeToJson(sanitizedResult)
                            else -> BinaryObjectCodec.encodeToJson(sanitizedResult)
                        }
                    }
                } catch (toolErr: Throwable) {
                    if (toolErr is CancellationException) throw toolErr
                    val errMsg = toolErr.message ?: toolErr.toString()
                    listener?.onToolFailed(entry.id, entry.name, errMsg)
                    llmPayloadJson = BinaryObjectCodec.valueToJson(
                        BinaryValue.ofObject(mapOf("error" to BinaryValue.ofString(errMsg)))
                    )
                }

                messages.add(
                    AiChatMessage(
                        role = "tool",
                        toolCallId = entry.id.ifBlank { "call_${entry.name}" },
                        name = entry.name,
                        content = llmPayloadJson,
                        images = toolImages
                    )
                )
            }

            runStreamTurn(reasoningMode, depth + 1, controller)
            return
        }

        val finalText = accumulatedText.toString()
        if (finalText.isNotBlank()) {
            if (accumulatedReasoning.isNotBlank()) {
                listener?.onReasoningUpdated(
                    thinkingText = accumulatedReasoning.toString().trim(),
                    reasoningMode = reasoningMode.wireValue,
                    isFinished = true
                )
            }
            messages.add(AiChatMessage(role = "assistant", content = finalText))
        }
    }

    private fun setStreamingState(streaming: Boolean) {
        if (isStreaming != streaming) {
            isStreaming = streaming
            listener?.onStreamingChanged(streaming)
        }
    }

    private fun extractPreviewBase64(result: Any?): String? = when (result) {
        is BinaryValue -> result["previewBase64"]?.asString()?.takeIf { it.isNotBlank() }
        is Map<*, *> -> result["previewBase64"]?.toString()?.takeIf { it.isNotBlank() }
        else -> null
    }

    private fun omitPreviewBase64(result: Any?): Any? = when (result) {
        is BinaryValue -> {
            if ((result.isObject || result.isMap) && result.mapEntries.containsKey("previewBase64")) {
                val copy = LinkedHashMap(result.mapEntries)
                copy["previewBase64"] = BinaryValue.ofString("<omitted_base64_png_rendered_in_ui>")
                BinaryValue.ofObject(copy)
            } else {
                result
            }
        }
        is Map<*, *> -> {
            if (result.containsKey("previewBase64")) {
                val copy = LinkedHashMap<String, Any?>()
                for ((k, v) in result) {
                    if (k != null) {
                        copy[k.toString()] = if (k == "previewBase64") {
                            "<omitted_base64_png_rendered_in_ui>"
                        } else {
                            v
                        }
                    }
                }
                copy
            } else {
                result
            }
        }
        else -> result
    }

    private fun pruneOldImages(
        source: List<AiChatMessage>,
        retainCount: Int
    ): List<AiChatMessage> {
        val imageIndices = source.indices.filter { source[it].images.isNotEmpty() }
        if (imageIndices.size <= retainCount) {
            return source.toList()
        }
        val keepFrom = if (retainCount <= 0) imageIndices.size else imageIndices.size - retainCount
        val stripIndices = imageIndices.subList(0, keepFrom).toSet()
        return source.mapIndexed { idx, msg ->
            if (idx in stripIndices) msg.copy(images = emptyList()) else msg
        }
    }

    companion object {
        const val DEFAULT_MAX_TOOL_LOOP_DEPTH = 8
        const val MAX_TOOL_LOOP_DEPTH = DEFAULT_MAX_TOOL_LOOP_DEPTH
    }
}
