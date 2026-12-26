package com.nexustools.knode.aitooling.providers

import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.modules.url.URLSearchParams

/**
 * Wire formatter and SSE delta normalizer for Google Gemini API-key endpoints.
 */
object GeminiWire {
    fun buildEndpoint(
        baseUrl: String,
        modelId: String,
        streaming: Boolean,
        apiKey: String
    ): String {
        val cleanBase = baseUrl.trimEnd('/')
        val encodedModel = URLSearchParams.encodeFormComponent(modelId).replace("+", "%20")
        val action = if (streaming) "streamGenerateContent?alt=sse" else "generateContent"
        val keySuffix = if (apiKey.isNotBlank()) {
            val sep = if (streaming) "&" else "?"
            "${sep}key=${URLSearchParams.encodeFormComponent(apiKey)}"
        } else {
            ""
        }
        return "$cleanBase/v1beta/models/$encodedModel:$action$keySuffix"
    }

    fun buildHeaders(streaming: Boolean): Map<String, String> = linkedMapOf(
        "Content-Type" to "application/json",
        "Accept" to if (streaming) "text/event-stream" else "application/json"
    )

    fun buildParts(item: ChatHistoryItem): List<BinaryValue> {
        val parts = mutableListOf<BinaryValue>()
        if (item.text.isNotEmpty() || item.images.isEmpty()) {
            parts.add(BinaryValue.ofObject(mapOf("text" to BinaryValue.ofString(item.text))))
        }
        for (img in item.images) {
            parts.add(
                BinaryValue.ofObject(
                    mapOf(
                        "inlineData" to BinaryValue.ofObject(
                            linkedMapOf(
                                "mimeType" to BinaryValue.ofString(img.mimeType),
                                "data" to BinaryValue.ofString(img.base64Data)
                            )
                        )
                    )
                )
            )
        }
        return parts
    }

    fun buildChatRequestJson(
        history: List<ChatHistoryItem>,
        userPrompt: String,
        thinkingLevel: String?
    ): String {
        val sysBuilder = StringBuilder()
        val contents = mutableListOf<BinaryValue>()

        for (item in history) {
            if (item.type == "system") {
                if (sysBuilder.isNotEmpty()) sysBuilder.append("\n\n")
                sysBuilder.append(item.text)
            } else {
                val role = if (item.type == "model" || item.type == "assistant") "model" else "user"
                contents.add(
                    BinaryValue.ofObject(
                        linkedMapOf(
                            "role" to BinaryValue.ofString(role),
                            "parts" to BinaryValue.ofArray(buildParts(item))
                        )
                    )
                )
            }
        }
        contents.add(
            BinaryValue.ofObject(
                linkedMapOf(
                    "role" to BinaryValue.ofString("user"),
                    "parts" to BinaryValue.ofArray(listOf(BinaryValue.ofObject(mapOf("text" to BinaryValue.ofString(userPrompt)))))
                )
            )
        )

        val root = linkedMapOf<String, BinaryValue>(
            "contents" to BinaryValue.ofArray(contents)
        )
        if (sysBuilder.isNotEmpty()) {
            root["systemInstruction"] = BinaryValue.ofObject(
                mapOf("parts" to BinaryValue.ofArray(listOf(BinaryValue.ofObject(mapOf("text" to BinaryValue.ofString(sysBuilder.toString()))))))
            )
        }
        if (!thinkingLevel.isNullOrBlank() && thinkingLevel != "none") {
            root["generationConfig"] = BinaryValue.ofObject(
                mapOf("thinkingConfig" to BinaryValue.ofObject(mapOf("thinkingLevel" to BinaryValue.ofString(thinkingLevel))))
            )
        }
        return BinaryObjectCodec.valueToJson(BinaryValue.ofObject(root))
    }

    fun buildStreamRequestJson(payload: AiStreamRequestPayload): String {
        val sysBuilder = StringBuilder()
        val contents = mutableListOf<BinaryValue>()

        var idx = 0
        while (idx < payload.messages.size) {
            val msg = payload.messages[idx]
            when {
                msg.role == "system" -> {
                    val content = msg.content.orEmpty()
                    if (content.isNotEmpty()) {
                        if (sysBuilder.isNotEmpty()) sysBuilder.append("\n\n")
                        sysBuilder.append(content)
                    }
                    idx++
                }
                msg.role == "tool" -> {
                    val fnParts = mutableListOf<BinaryValue>()
                    val pendingImages = mutableListOf<ChatImageAttachment>()
                    while (idx < payload.messages.size && payload.messages[idx].role == "tool") {
                        val toolMsg = payload.messages[idx]
                        val parsedResp = WireJsonSupport.parseToolResponseObject(toolMsg.content, toolMsg.name ?: "tool")
                        fnParts.add(
                            BinaryValue.ofObject(
                                mapOf(
                                    "functionResponse" to BinaryValue.ofObject(
                                        linkedMapOf(
                                            "name" to BinaryValue.ofString(toolMsg.name ?: "tool"),
                                            "response" to parsedResp
                                        )
                                    )
                                )
                            )
                        )
                        if (toolMsg.images.isNotEmpty()) {
                            pendingImages.addAll(toolMsg.images)
                        }
                        idx++
                    }
                    contents.add(
                        BinaryValue.ofObject(
                            linkedMapOf(
                                "role" to BinaryValue.ofString("function"),
                                "parts" to BinaryValue.ofArray(fnParts)
                            )
                        )
                    )
                    if (pendingImages.isNotEmpty()) {
                        val imgParts = mutableListOf<BinaryValue>(
                            BinaryValue.ofObject(mapOf("text" to BinaryValue.ofString("Tool image output:")))
                        )
                        for (img in pendingImages) {
                            imgParts.add(
                                BinaryValue.ofObject(
                                    mapOf(
                                        "inlineData" to BinaryValue.ofObject(
                                            linkedMapOf(
                                                "mimeType" to BinaryValue.ofString(img.mimeType),
                                                "data" to BinaryValue.ofString(img.base64Data)
                                            )
                                        )
                                    )
                                )
                            )
                        }
                        contents.add(
                            BinaryValue.ofObject(
                                linkedMapOf(
                                    "role" to BinaryValue.ofString("user"),
                                    "parts" to BinaryValue.ofArray(imgParts)
                                )
                            )
                        )
                    }
                }
                msg.role == "assistant" && !msg.toolCalls.isNullOrEmpty() -> {
                    val parts = mutableListOf<BinaryValue>()
                    if (!msg.content.isNullOrEmpty()) {
                        parts.add(BinaryValue.ofObject(mapOf("text" to BinaryValue.ofString(msg.content))))
                    }
                    for (tc in msg.toolCalls) {
                        val argsObj = WireJsonSupport.parseToolArgumentsObject(tc.function.arguments, tc.function.name)
                        parts.add(
                            BinaryValue.ofObject(
                                mapOf(
                                    "functionCall" to BinaryValue.ofObject(
                                        linkedMapOf(
                                            "name" to BinaryValue.ofString(tc.function.name),
                                            "args" to argsObj
                                        )
                                    )
                                )
                            )
                        )
                    }
                    contents.add(
                        BinaryValue.ofObject(
                            linkedMapOf(
                                "role" to BinaryValue.ofString("model"),
                                "parts" to BinaryValue.ofArray(parts)
                            )
                        )
                    )
                    idx++
                }
                else -> {
                    val role = if (msg.role == "assistant") "model" else "user"
                    val parts = mutableListOf<BinaryValue>()
                    val text = msg.content.orEmpty()
                    if (text.isNotEmpty() || msg.images.isEmpty()) {
                        parts.add(BinaryValue.ofObject(mapOf("text" to BinaryValue.ofString(text))))
                    }
                    if (role == "user" && msg.images.isNotEmpty()) {
                        for (img in msg.images) {
                            parts.add(
                                BinaryValue.ofObject(
                                    mapOf(
                                        "inlineData" to BinaryValue.ofObject(
                                            linkedMapOf(
                                                "mimeType" to BinaryValue.ofString(img.mimeType),
                                                "data" to BinaryValue.ofString(img.base64Data)
                                            )
                                        )
                                    )
                                )
                            )
                        }
                    }
                    contents.add(
                        BinaryValue.ofObject(
                            linkedMapOf(
                                "role" to BinaryValue.ofString(role),
                                "parts" to BinaryValue.ofArray(parts)
                            )
                        )
                    )
                    idx++
                }
            }
        }

        val root = linkedMapOf<String, BinaryValue>(
            "contents" to BinaryValue.ofArray(contents)
        )
        if (sysBuilder.isNotEmpty()) {
            root["systemInstruction"] = BinaryValue.ofObject(
                mapOf("parts" to BinaryValue.ofArray(listOf(BinaryValue.ofObject(mapOf("text" to BinaryValue.ofString(sysBuilder.toString()))))))
            )
        }
        if (payload.tools.isNotEmpty()) {
            val decls = payload.tools.map { t ->
                BinaryValue.ofObject(
                    linkedMapOf(
                        "name" to BinaryValue.ofString(t.function.name),
                        "description" to BinaryValue.ofString(t.function.description),
                        "parameters" to t.function.parameters.toBinaryValue()
                    )
                )
            }
            root["tools"] = BinaryValue.ofArray(
                listOf(BinaryValue.ofObject(mapOf("functionDeclarations" to BinaryValue.ofArray(decls))))
            )
        }
        if (payload.reasoningEffort != "none") {
            val geminiLevel = when (payload.reasoningEffort) {
                "low" -> "low"
                "high", "max", "xhigh" -> "high"
                else -> "medium"
            }
            root["generationConfig"] = BinaryValue.ofObject(
                mapOf(
                    "thinkingConfig" to BinaryValue.ofObject(
                        mapOf("thinkingLevel" to BinaryValue.ofString(geminiLevel))
                    )
                )
            )
        }
        return BinaryObjectCodec.valueToJson(BinaryValue.ofObject(root))
    }

    data class ParsedGeminiEvent(
        val deltas: List<AiStreamEvent.Delta>,
        val inputTokens: Int? = null,
        val outputTokens: Int? = null,
        val nextToolIndex: Int,
        val errorMessage: String? = null
    )

    fun parseSseJson(dataStr: String, startToolIndex: Int): ParsedGeminiEvent {
        val root = BinaryObjectCodec.jsonToValue(dataStr)
        val errObj = root["error"]
        if (errObj != null && !errObj.isNull) {
            val msg = errObj["message"]?.asString() ?: BinaryObjectCodec.valueToJson(errObj)
            return ParsedGeminiEvent(deltas = emptyList(), nextToolIndex = startToolIndex, errorMessage = msg)
        }

        val usage = root["usageMetadata"]
        val inTok = usage?.get("promptTokenCount")?.let { if (it.isNull) null else it.asInt() }
        val outTok = usage?.get("candidatesTokenCount")?.let { if (it.isNull) null else it.asInt() }

        val parts = root["candidates"]?.get(0)?.get("content")?.get("parts")?.arrayElements.orEmpty()
        val deltas = mutableListOf<AiStreamEvent.Delta>()
        var toolIdx = startToolIndex

        for (p in parts) {
            val isThought = p["thought"]?.asBoolean() ?: false
            val text = p["text"]?.asString()
            val fnCall = p["functionCall"]
            when {
                isThought && !text.isNullOrEmpty() -> {
                    deltas.add(AiStreamEvent.Delta(reasoningContent = text))
                }
                !text.isNullOrEmpty() -> {
                    deltas.add(AiStreamEvent.Delta(content = text))
                }
                fnCall != null && !fnCall.isNull -> {
                    val idx = toolIdx++
                    val fnName = fnCall["name"]?.asString().orEmpty()
                    val argsVal = fnCall["args"] ?: BinaryValue.ofObject(emptyMap())
                    deltas.add(
                        AiStreamEvent.Delta(
                            toolCalls = listOf(
                                AiToolCallDelta(
                                    index = idx,
                                    id = "call_gemini_$idx",
                                    function = AiToolCallDeltaFunction(
                                        name = fnName,
                                        arguments = BinaryObjectCodec.valueToJson(argsVal)
                                    )
                                )
                            )
                        )
                    )
                }
            }
        }
        return ParsedGeminiEvent(
            deltas = deltas,
            inputTokens = inTok,
            outputTokens = outTok,
            nextToolIndex = toolIdx
        )
    }
}
