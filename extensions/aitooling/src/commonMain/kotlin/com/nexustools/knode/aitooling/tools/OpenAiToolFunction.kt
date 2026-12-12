package com.nexustools.knode.aitooling.tools

import com.nexustools.knode.codecs.BinaryValue

/**
 * Function descriptor embedded inside an [OpenAiToolSchema].
 */
data class OpenAiToolFunction(
    val name: String,
    val description: String,
    val parameters: OpenAiToolFunctionParameters = OpenAiToolFunctionParameters()
) {
    fun toBinaryValue(): BinaryValue = BinaryValue.ofObject(
        linkedMapOf(
            "name" to BinaryValue.ofString(name),
            "description" to BinaryValue.ofString(description),
            "parameters" to parameters.toBinaryValue()
        )
    )
}
