package com.nexustools.knode.aitooling.tools

import com.nexustools.knode.codecs.BinaryValue

/**
 * JSON Schema parameter specification for an [OpenAiToolFunction].
 */
data class OpenAiToolFunctionParameters(
    val type: String = "object",
    val properties: Map<String, BinaryValue> = emptyMap(),
    val required: List<String>? = null
) {
    fun toBinaryValue(): BinaryValue {
        val fields = linkedMapOf<String, BinaryValue>(
            "type" to BinaryValue.ofString(type),
            "properties" to BinaryValue.ofObject(properties)
        )
        if (!required.isNullOrEmpty()) {
            fields["required"] = BinaryValue.ofArray(required.map { BinaryValue.ofString(it) })
        }
        return BinaryValue.ofObject(fields)
    }
}
