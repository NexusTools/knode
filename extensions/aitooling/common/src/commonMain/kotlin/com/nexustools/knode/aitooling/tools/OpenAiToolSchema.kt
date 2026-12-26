package com.nexustools.knode.aitooling.tools

import com.nexustools.knode.codecs.BinaryValue

/**
 * OpenAI, Anthropic, and Gemini compatible function tool schema descriptor.
 */
data class OpenAiToolSchema(
    val type: String = "function",
    val function: OpenAiToolFunction
) {
    fun toBinaryValue(): BinaryValue = BinaryValue.ofObject(
        linkedMapOf(
            "type" to BinaryValue.ofString(type),
            "function" to function.toBinaryValue()
        )
    )
}
