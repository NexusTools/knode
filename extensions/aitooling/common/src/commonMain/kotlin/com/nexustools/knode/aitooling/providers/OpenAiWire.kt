package com.nexustools.knode.aitooling.providers

import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.codecs.BinaryValue

/**
 * Shared OpenAI-compatible wire formatter and SSE delta parser reused by provider modules.
 */
object OpenAiWire {
    fun formatHistoryMessageContent(item: ChatHistoryItem): BinaryValue {
        if (item.images.isEmpty()) {
            return BinaryValue.ofString(item.text)
        }
        val parts = mutableListOf<BinaryValue>()
        if (item.text.isNotEmpty()) {
            parts.add(
                BinaryValue.ofObject(
                    linkedMapOf(
                        "type" to BinaryValue.ofString("text"),
                        "text" to BinaryValue.ofString(item.text)
                    )
                )
            )
        }
        for (img in item.images) {
            parts.add(
                BinaryValue.ofObject(
                    linkedMapOf(
                        "type" to BinaryValue.ofString("image_url"),
                        "image_url" to BinaryValue.ofObject(
                            mapOf("url" to BinaryValue.ofString("data:${img.mimeType};base64,${img.base64Data}"))
                        )
                    )
                )
            )
        }
        return BinaryValue.ofArray(parts)
    }

    fun buildHistoryMessages(
        history: List<ChatHistoryItem>,
        userPrompt: String
    ): List<BinaryValue> {
        val messages = mutableListOf<BinaryValue>()
        for (item in history) {
            val role = when (item.type) {
                "system" -> "system"
                "model", "assistant" -> "assistant"
                else -> "user"
            }
            messages.add(
                BinaryValue.ofObject(
                    linkedMapOf(
                        "role" to BinaryValue.ofString(role),
                        "content" to formatHistoryMessageContent(item)
                    )
                )
            )
        }
        if (userPrompt.isNotEmpty()) {
            messages.add(
                BinaryValue.ofObject(
                    linkedMapOf(
                        "role" to BinaryValue.ofString("user"),
                        "content" to BinaryValue.ofString(userPrompt)
                    )
                )
            )
        }
        return messages
    }

    fun buildStreamRequestJson(payload: AiStreamRequestPayload): String {
        val modelId = payload.model.substringBefore(":").ifBlank { payload.model }
        val messages = mutableListOf<BinaryValue>()
        var idx = 0
        while (idx < payload.messages.size) {
            val msg = payload.messages[idx]
            if (msg.role == "tool") {
                val pendingImages = mutableListOf<ChatImageAttachment>()
                while (idx < payload.messages.size && payload.messages[idx].role == "tool") {
                    val toolMsg = payload.messages[idx]
                    val fields = linkedMapOf<String, BinaryValue>(
                        "role" to BinaryValue.ofString("tool"),
                        "content" to BinaryValue.ofString(toolMsg.content ?: "")
                    )
                    toolMsg.name?.let { fields["name"] = BinaryValue.ofString(it) }
                    toolMsg.toolCallId?.let { fields["tool_call_id"] = BinaryValue.ofString(it) }
                    messages.add(BinaryValue.ofObject(fields))
                    if (toolMsg.images.isNotEmpty()) {
                        pendingImages.addAll(toolMsg.images)
                    }
                    idx++
                }
                if (pendingImages.isNotEmpty()) {
                    val parts = mutableListOf<BinaryValue>(
                        BinaryValue.ofObject(
                            linkedMapOf(
                                "type" to BinaryValue.ofString("text"),
                                "text" to BinaryValue.ofString("Tool image output:")
                            )
                        )
                    )
                    for (img in pendingImages) {
                        parts.add(
                            BinaryValue.ofObject(
                                linkedMapOf(
                                    "type" to BinaryValue.ofString("image_url"),
                                    "image_url" to BinaryValue.ofObject(
                                        mapOf("url" to BinaryValue.ofString("data:${img.mimeType};base64,${img.base64Data}"))
                                    )
                                )
                            )
                        )
                    }
                    messages.add(
                        BinaryValue.ofObject(
                            linkedMapOf(
                                "role" to BinaryValue.ofString("user"),
                                "content" to BinaryValue.ofArray(parts)
                            )
                        )
                    )
                }
                continue
            }

            val fields = linkedMapOf<String, BinaryValue>(
                "role" to BinaryValue.ofString(msg.role)
            )
            if (msg.role == "user" && msg.images.isNotEmpty()) {
                val parts = mutableListOf<BinaryValue>()
                val text = msg.content.orEmpty()
                if (text.isNotEmpty()) {
                    parts.add(
                        BinaryValue.ofObject(
                            linkedMapOf(
                                "type" to BinaryValue.ofString("text"),
                                "text" to BinaryValue.ofString(text)
                            )
                        )
                    )
                }
                for (img in msg.images) {
                    parts.add(
                        BinaryValue.ofObject(
                            linkedMapOf(
                                "type" to BinaryValue.ofString("image_url"),
                                "image_url" to BinaryValue.ofObject(
                                    mapOf("url" to BinaryValue.ofString("data:${img.mimeType};base64,${img.base64Data}"))
                                )
                            )
                        )
                    )
                }
                fields["content"] = BinaryValue.ofArray(parts)
            } else if (msg.content != null) {
                fields["content"] = BinaryValue.ofString(msg.content)
            } else if (msg.toolCalls.isNullOrEmpty()) {
                fields["content"] = BinaryValue.ofString("")
            } else {
                fields["content"] = BinaryValue.Null
            }
            msg.name?.let { fields["name"] = BinaryValue.ofString(it) }
            msg.toolCallId?.let { fields["tool_call_id"] = BinaryValue.ofString(it) }
            msg.toolCalls?.takeIf { it.isNotEmpty() }?.let { calls ->
                fields["tool_calls"] = BinaryValue.ofArray(
                    calls.map { tc ->
                        BinaryValue.ofObject(
                            linkedMapOf(
                                "id" to BinaryValue.ofString(tc.id),
                                "type" to BinaryValue.ofString(tc.type),
                                "function" to BinaryValue.ofObject(
                                    linkedMapOf(
                                        "name" to BinaryValue.ofString(tc.function.name),
                                        "arguments" to BinaryValue.ofString(tc.function.arguments)
                                    )
                                )
                            )
                        )
                    }
                )
            }
            messages.add(BinaryValue.ofObject(fields))
            idx++
        }

        val root = linkedMapOf<String, BinaryValue>(
            "model" to BinaryValue.ofString(modelId),
            "messages" to BinaryValue.ofArray(messages),
            "stream" to BinaryValue.ofBoolean(payload.stream),
            "temperature" to BinaryValue.ofDouble(payload.temperature),
            "reasoning_effort" to BinaryValue.ofString(payload.reasoningEffort)
        )
        if (payload.tools.isNotEmpty()) {
            root["tools"] = BinaryValue.ofArray(payload.tools.map { it.toBinaryValue() })
            root["tool_choice"] = BinaryValue.ofString(payload.toolChoice)
        }
        payload.reasoningLevel?.let { root["reasoning_level"] = BinaryValue.ofString(it.wireValue) }
        payload.maxReasoningTokens?.let { root["max_reasoning_tokens"] = BinaryValue.ofInt(it) }

        return BinaryObjectCodec.valueToJson(BinaryValue.ofObject(root))
    }

    data class ParsedOpenAiDelta(
        val event: AiStreamEvent.Delta?,
        val inputTokens: Int? = null,
        val outputTokens: Int? = null,
        val errorMessage: String? = null
    )

    fun parseSseJson(dataStr: String): ParsedOpenAiDelta {
        val root = BinaryObjectCodec.jsonToValue(dataStr)
        val errObj = root["error"]
        if (errObj != null && !errObj.isNull) {
            val msg = errObj["message"]?.asString() ?: errObj.asString() ?: BinaryObjectCodec.valueToJson(errObj)
            return ParsedOpenAiDelta(event = null, errorMessage = msg)
        }

        val usageVal = root["usage"]
        val inTok = usageVal?.get("prompt_tokens")?.let { if (it.isNull) null else it.asInt() }
        val outTok = usageVal?.get("completion_tokens")?.let { if (it.isNull) null else it.asInt() }

        val choice = root["choices"]?.get(0)
        val delta = choice?.get("delta")
        if (delta == null || delta.isNull) {
            val fallbackText = choice?.get("text")?.asString()
            val event = if (!fallbackText.isNullOrEmpty()) AiStreamEvent.Delta(content = fallbackText) else null
            return ParsedOpenAiDelta(event = event, inputTokens = inTok, outputTokens = outTok)
        }

        val content = delta["content"]?.asString() ?: delta["text"]?.asString()
        val reasoning = delta["reasoning_content"]?.asString()
            ?: delta["reasoning"]?.asString()
            ?: delta["thought"]?.asString()

        val toolCallsVal = delta["tool_calls"]
        val toolCalls = if (toolCallsVal != null && toolCallsVal.isArray) {
            toolCallsVal.arrayElements.map { tc ->
                val fn = tc["function"]
                AiToolCallDelta(
                    index = tc["index"]?.asInt() ?: 0,
                    id = tc["id"]?.asString(),
                    function = if (fn != null && !fn.isNull) {
                        AiToolCallDeltaFunction(
                            name = fn["name"]?.asString(),
                            arguments = fn["arguments"]?.asString()
                        )
                    } else {
                        null
                    }
                )
            }
        } else {
            emptyList()
        }

        val deltaEvent = if (!content.isNullOrEmpty() || !reasoning.isNullOrEmpty() || toolCalls.isNotEmpty()) {
            AiStreamEvent.Delta(
                content = content?.takeIf { it.isNotEmpty() },
                reasoningContent = reasoning?.takeIf { it.isNotEmpty() },
                toolCalls = toolCalls
            )
        } else {
            null
        }
        return ParsedOpenAiDelta(event = deltaEvent, inputTokens = inTok, outputTokens = outTok)
    }
}
