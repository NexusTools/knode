package com.nexustools.knode.aitooling.mcp

import com.nexustools.knode.codecs.BinaryValue

/**
 * Prompt template result returned by `prompts/get`.
 */
data class McpPromptResult(
    val description: String? = null,
    val messages: List<Message> = emptyList()
) {
    data class Message(
        val role: String,
        val text: String
    ) {
        fun toBinaryValue(): BinaryValue = BinaryValue.ofObject(
            linkedMapOf(
                "role" to BinaryValue.ofString(role),
                "content" to BinaryValue.ofObject(
                    linkedMapOf(
                        "type" to BinaryValue.ofString("text"),
                        "text" to BinaryValue.ofString(text)
                    )
                )
            )
        )

        companion object {
            fun fromBinaryValue(value: BinaryValue): Message {
                val role = value["role"]?.asString() ?: "user"
                val contentVal = value["content"]
                val text = when {
                    contentVal == null || contentVal.isNull -> ""
                    contentVal.isString -> contentVal.asString().orEmpty()
                    contentVal.isArray -> contentVal.arrayElements.mapNotNull { it["text"]?.asString() }.joinToString("\n")
                    else -> contentVal["text"]?.asString().orEmpty()
                }
                return Message(role = role, text = text)
            }
        }
    }

    fun toBinaryValue(): BinaryValue {
        val fields = linkedMapOf<String, BinaryValue>(
            "messages" to BinaryValue.ofArray(messages.map { it.toBinaryValue() })
        )
        description?.let { fields["description"] = BinaryValue.ofString(it) }
        return BinaryValue.ofObject(fields)
    }

    companion object {
        fun fromBinaryValue(value: BinaryValue): McpPromptResult {
            val desc = value["description"]?.asString()
            val msgs = value["messages"]?.takeIf { it.isArray }?.arrayElements
                ?.map { Message.fromBinaryValue(it) }
                .orEmpty()
            return McpPromptResult(description = desc, messages = msgs)
        }
    }
}
