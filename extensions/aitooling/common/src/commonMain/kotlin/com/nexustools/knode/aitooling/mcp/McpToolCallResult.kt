package com.nexustools.knode.aitooling.mcp

import com.nexustools.knode.codecs.BinaryValue

/**
 * Result returned by an MCP `tools/call` invocation.
 */
data class McpToolCallResult(
    val content: List<BinaryValue> = emptyList(),
    val isError: Boolean = false,
    val structuredContent: BinaryValue? = null
) {
    fun textContent(): String = content.mapNotNull { item ->
        val type = item["type"]?.asString()
        if (type == null || type == "text") {
            item["text"]?.asString()
        } else {
            null
        }
    }.joinToString("\n")

    fun toBinaryValue(): BinaryValue {
        val fields = linkedMapOf<String, BinaryValue>(
            "content" to BinaryValue.ofArray(content),
            "isError" to BinaryValue.ofBoolean(isError)
        )
        if (structuredContent != null && !structuredContent.isNull) {
            fields["structuredContent"] = structuredContent
        }
        return BinaryValue.ofObject(fields)
    }

    companion object {
        fun text(text: String, isError: Boolean = false): McpToolCallResult = McpToolCallResult(
            content = listOf(
                BinaryValue.ofObject(
                    linkedMapOf(
                        "type" to BinaryValue.ofString("text"),
                        "text" to BinaryValue.ofString(text)
                    )
                )
            ),
            isError = isError
        )

        fun fromBinaryValue(value: BinaryValue): McpToolCallResult {
            val contentList = value["content"]?.takeIf { it.isArray }?.arrayElements.orEmpty()
            val isErr = value["isError"]?.asBoolean() ?: false
            val structured = value["structuredContent"]?.takeIf { !it.isNull }
            return McpToolCallResult(
                content = contentList,
                isError = isErr,
                structuredContent = structured
            )
        }
    }
}
