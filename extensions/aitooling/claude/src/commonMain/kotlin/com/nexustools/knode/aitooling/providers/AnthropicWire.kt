package com.nexustools.knode.aitooling.providers

import com.nexustools.knode.aitooling.internal.PlatformAiTooling
import com.nexustools.knode.aitooling.tools.OpenAiToolSchema
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.codecs.BinaryValue

/**
 * Wire formatter and SSE delta normalizer for Anthropic Claude `/v1/messages`.
 */
object AnthropicWire {
    fun buildHeaders(apiKey: String, streaming: Boolean): Map<String, String> {
        val headers = linkedMapOf(
            "Content-Type" to "application/json",
            "anthropic-version" to "2023-06-01"
        )
        if (apiKey.isNotBlank()) {
            headers["x-api-key"] = apiKey
        }
        headers["Accept"] = if (streaming) "text/event-stream" else "application/json"
        if (PlatformAiTooling.isBrowserEnvironment()) {
            headers["anthropic-dangerous-direct-browser-access"] = "true"
        }
        return headers
    }

    fun formatHistoryMessageContent(item: ChatHistoryItem): BinaryValue {
        if (item.images.isEmpty()) {
            return BinaryValue.ofString(item.text)
        }
        val blocks = mutableListOf<BinaryValue>()
        for (img in item.images) {
            blocks.add(
                BinaryValue.ofObject(
                    linkedMapOf(
                        "type" to BinaryValue.ofString("image"),
                        "source" to BinaryValue.ofObject(
                            linkedMapOf(
                                "type" to BinaryValue.ofString("base64"),
                                "media_type" to BinaryValue.ofString(img.mimeType),
                                "data" to BinaryValue.ofString(img.base64Data)
                            )
                        )
                    )
                )
            )
        }
        if (item.text.isNotEmpty()) {
            blocks.add(
                BinaryValue.ofObject(
                    linkedMapOf(
                        "type" to BinaryValue.ofString("text"),
                        "text" to BinaryValue.ofString(item.text)
                    )
                )
            )
        }
        return BinaryValue.ofArray(blocks)
    }

    fun buildChatRequestJson(
        modelId: String,
        history: List<ChatHistoryItem>,
        userPrompt: String,
        reasoning: ResolvedReasoningConfig,
        stream: Boolean
    ): String {
        val systemBuilder = StringBuilder()
        val messages = mutableListOf<BinaryValue>()
        for (item in history) {
            if (item.type == "system") {
                if (systemBuilder.isNotEmpty()) systemBuilder.append("\n\n")
                systemBuilder.append(item.text)
            } else {
                val role = if (item.type == "model" || item.type == "assistant") "assistant" else "user"
                messages.add(
                    BinaryValue.ofObject(
                        linkedMapOf(
                            "role" to BinaryValue.ofString(role),
                            "content" to formatHistoryMessageContent(item)
                        )
                    )
                )
            }
        }
        messages.add(
            BinaryValue.ofObject(
                linkedMapOf(
                    "role" to BinaryValue.ofString("user"),
                    "content" to BinaryValue.ofString(userPrompt)
                )
            )
        )

        val root = linkedMapOf<String, BinaryValue>(
            "model" to BinaryValue.ofString(modelId),
            "max_tokens" to BinaryValue.ofInt(8192),
            "messages" to BinaryValue.ofArray(messages),
            "stream" to BinaryValue.ofBoolean(stream)
        )
        if (systemBuilder.isNotEmpty()) {
            root["system"] = BinaryValue.ofString(systemBuilder.toString())
        }
        buildThinkingBlock(reasoning)?.let { root["thinking"] = it }
        return BinaryObjectCodec.valueToJson(BinaryValue.ofObject(root))
    }

    fun buildStreamRequestJson(payload: AiStreamRequestPayload): String {
        val systemBuilder = StringBuilder()
        val anthropicMessages = mutableListOf<BinaryValue>()

        var idx = 0
        while (idx < payload.messages.size) {
            val msg = payload.messages[idx]
            when {
                msg.role == "system" -> {
                    val content = msg.content.orEmpty()
                    if (content.isNotEmpty()) {
                        if (systemBuilder.isNotEmpty()) systemBuilder.append("\n\n")
                        systemBuilder.append(content)
                    }
                    idx++
                }
                msg.role == "tool" -> {
                    val toolBlocks = mutableListOf<BinaryValue>()
                    while (idx < payload.messages.size && payload.messages[idx].role == "tool") {
                        val toolMsg = payload.messages[idx]
                        val contentVal: BinaryValue = if (toolMsg.images.isNotEmpty()) {
                            val parts = mutableListOf<BinaryValue>()
                            val text = toolMsg.content.orEmpty()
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
                            for (img in toolMsg.images) {
                                parts.add(
                                    BinaryValue.ofObject(
                                        linkedMapOf(
                                            "type" to BinaryValue.ofString("image"),
                                            "source" to BinaryValue.ofObject(
                                                linkedMapOf(
                                                    "type" to BinaryValue.ofString("base64"),
                                                    "media_type" to BinaryValue.ofString(img.mimeType),
                                                    "data" to BinaryValue.ofString(img.base64Data)
                                                )
                                            )
                                        )
                                    )
                                )
                            }
                            BinaryValue.ofArray(parts)
                        } else {
                            BinaryValue.ofString(toolMsg.content ?: "{}")
                        }
                        toolBlocks.add(
                            BinaryValue.ofObject(
                                linkedMapOf(
                                    "type" to BinaryValue.ofString("tool_result"),
                                    "tool_use_id" to BinaryValue.ofString(toolMsg.toolCallId ?: "tool_call_0"),
                                    "content" to contentVal
                                )
                            )
                        )
                        idx++
                    }
                    anthropicMessages.add(
                        BinaryValue.ofObject(
                            linkedMapOf(
                                "role" to BinaryValue.ofString("user"),
                                "content" to BinaryValue.ofArray(toolBlocks)
                            )
                        )
                    )
                }
                msg.role == "assistant" && !msg.toolCalls.isNullOrEmpty() -> {
                    val blocks = mutableListOf<BinaryValue>()
                    if (!msg.content.isNullOrEmpty()) {
                        blocks.add(
                            BinaryValue.ofObject(
                                linkedMapOf(
                                    "type" to BinaryValue.ofString("text"),
                                    "text" to BinaryValue.ofString(msg.content)
                                )
                            )
                        )
                    }
                    for (tc in msg.toolCalls) {
                        val parsedInput = WireJsonSupport.parseToolArgumentsObject(tc.function.arguments, tc.function.name)
                        blocks.add(
                            BinaryValue.ofObject(
                                linkedMapOf(
                                    "type" to BinaryValue.ofString("tool_use"),
                                    "id" to BinaryValue.ofString(tc.id),
                                    "name" to BinaryValue.ofString(tc.function.name),
                                    "input" to parsedInput
                                )
                            )
                        )
                    }
                    anthropicMessages.add(
                        BinaryValue.ofObject(
                            linkedMapOf(
                                "role" to BinaryValue.ofString("assistant"),
                                "content" to BinaryValue.ofArray(blocks)
                            )
                        )
                    )
                    idx++
                }
                else -> {
                    val role = if (msg.role == "assistant") "assistant" else "user"
                    val contentVal: BinaryValue = if (role == "user" && msg.images.isNotEmpty()) {
                        val blocks = mutableListOf<BinaryValue>()
                        for (img in msg.images) {
                            blocks.add(
                                BinaryValue.ofObject(
                                    linkedMapOf(
                                        "type" to BinaryValue.ofString("image"),
                                        "source" to BinaryValue.ofObject(
                                            linkedMapOf(
                                                "type" to BinaryValue.ofString("base64"),
                                                "media_type" to BinaryValue.ofString(img.mimeType),
                                                "data" to BinaryValue.ofString(img.base64Data)
                                            )
                                        )
                                    )
                                )
                            )
                        }
                        val text = msg.content.orEmpty()
                        if (text.isNotEmpty()) {
                            blocks.add(
                                BinaryValue.ofObject(
                                    linkedMapOf(
                                        "type" to BinaryValue.ofString("text"),
                                        "text" to BinaryValue.ofString(text)
                                    )
                                )
                            )
                        }
                        BinaryValue.ofArray(blocks)
                    } else {
                        BinaryValue.ofString(msg.content.orEmpty())
                    }
                    anthropicMessages.add(
                        BinaryValue.ofObject(
                            linkedMapOf(
                                "role" to BinaryValue.ofString(role),
                                "content" to contentVal
                            )
                        )
                    )
                    idx++
                }
            }
        }

        val root = linkedMapOf<String, BinaryValue>(
            "model" to BinaryValue.ofString(payload.model.substringBefore(":")),
            "max_tokens" to BinaryValue.ofInt(8192),
            "messages" to BinaryValue.ofArray(anthropicMessages),
            "stream" to BinaryValue.ofBoolean(true)
        )
        if (systemBuilder.isNotEmpty()) {
            root["system"] = BinaryValue.ofString(systemBuilder.toString())
        }
        if (payload.tools.isNotEmpty()) {
            root["tools"] = BinaryValue.ofArray(payload.tools.map(::toAnthropicTool))
        }
        if (payload.reasoningEffort != "none") {
            val budget = payload.maxReasoningTokens?.takeIf { it > 0 } ?: when (payload.reasoningEffort) {
                "low" -> 1024
                "high" -> 4096
                "max", "xhigh" -> 8192
                else -> 2048
            }
            root["thinking"] = BinaryValue.ofObject(
                linkedMapOf(
                    "type" to BinaryValue.ofString("enabled"),
                    "budget_tokens" to BinaryValue.ofInt(budget)
                )
            )
        }
        return BinaryObjectCodec.valueToJson(BinaryValue.ofObject(root))
    }

    private fun toAnthropicTool(tool: OpenAiToolSchema): BinaryValue = BinaryValue.ofObject(
        linkedMapOf(
            "name" to BinaryValue.ofString(tool.function.name),
            "description" to BinaryValue.ofString(tool.function.description),
            "input_schema" to tool.function.parameters.toBinaryValue()
        )
    )

    private fun buildThinkingBlock(reasoning: ResolvedReasoningConfig): BinaryValue? {
        val type = reasoning.claudeThinkingType ?: return null
        return if (type == "adaptive") {
            BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("adaptive")))
        } else {
            BinaryValue.ofObject(
                linkedMapOf(
                    "type" to BinaryValue.ofString(type),
                    "budget_tokens" to BinaryValue.ofInt(reasoning.claudeBudgetTokens ?: 2048)
                )
            )
        }
    }

    data class ParsedAnthropicEvent(
        val event: AiStreamEvent.Delta? = null,
        val inputTokens: Int? = null,
        val outputTokens: Int? = null,
        val nextToolCallIndex: Int,
        val errorMessage: String? = null
    )

    fun parseSseJson(dataStr: String, currentToolIndex: Int): ParsedAnthropicEvent {
        val root = BinaryObjectCodec.jsonToValue(dataStr)
        val type = root["type"]?.asString().orEmpty()
        var toolIdx = currentToolIndex

        if (type == "error") {
            val errMsg = root["error"]?.get("message")?.asString() ?: dataStr
            return ParsedAnthropicEvent(nextToolCallIndex = toolIdx, errorMessage = errMsg)
        }

        if (type == "message_start") {
            val inTok = root["message"]?.get("usage")?.get("input_tokens")?.let { if (it.isNull) null else it.asInt() }
            return ParsedAnthropicEvent(inputTokens = inTok, nextToolCallIndex = toolIdx)
        }

        if (type == "message_delta") {
            val outTok = root["usage"]?.get("output_tokens")?.let { if (it.isNull) null else it.asInt() }
            return ParsedAnthropicEvent(outputTokens = outTok, nextToolCallIndex = toolIdx)
        }

        if (type == "content_block_start") {
            val block = root["content_block"]
            if (block != null && block["type"]?.asString() == "tool_use") {
                toolIdx++
                val id = block["id"]?.asString() ?: "toolu_$toolIdx"
                val name = block["name"]?.asString().orEmpty()
                return ParsedAnthropicEvent(
                    event = AiStreamEvent.Delta(
                        toolCalls = listOf(
                            AiToolCallDelta(
                                index = toolIdx,
                                id = id,
                                function = AiToolCallDeltaFunction(name = name, arguments = "")
                            )
                        )
                    ),
                    nextToolCallIndex = toolIdx
                )
            }
            return ParsedAnthropicEvent(nextToolCallIndex = toolIdx)
        }

        if (type == "content_block_delta") {
            val delta = root["delta"]
            val deltaType = delta?.get("type")?.asString()
            return when (deltaType) {
                "text_delta" -> {
                    val text = delta["text"]?.asString()
                    ParsedAnthropicEvent(
                        event = if (!text.isNullOrEmpty()) AiStreamEvent.Delta(content = text) else null,
                        nextToolCallIndex = toolIdx
                    )
                }
                "thinking_delta" -> {
                    val thinking = delta["thinking"]?.asString()
                    ParsedAnthropicEvent(
                        event = if (!thinking.isNullOrEmpty()) AiStreamEvent.Delta(reasoningContent = thinking) else null,
                        nextToolCallIndex = toolIdx
                    )
                }
                "input_json_delta" -> {
                    val partial = delta["partial_json"]?.asString()
                    ParsedAnthropicEvent(
                        event = if (!partial.isNullOrEmpty()) {
                            AiStreamEvent.Delta(
                                toolCalls = listOf(
                                    AiToolCallDelta(
                                        index = maxOf(0, toolIdx),
                                        function = AiToolCallDeltaFunction(arguments = partial)
                                    )
                                )
                            )
                        } else {
                            null
                        },
                        nextToolCallIndex = toolIdx
                    )
                }
                else -> ParsedAnthropicEvent(nextToolCallIndex = toolIdx)
            }
        }

        return ParsedAnthropicEvent(nextToolCallIndex = toolIdx)
    }
}
