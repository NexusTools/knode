package com.nexustools.knode.aitooling.mcp

import com.nexustools.knode.codecs.BinaryValue

/**
 * MCP prompt descriptor returned by `prompts/list`.
 */
data class McpPromptInfo(
    val name: String,
    val description: String? = null,
    val arguments: List<Argument> = emptyList()
) {
    data class Argument(
        val name: String,
        val description: String? = null,
        val required: Boolean = false
    ) {
        fun toBinaryValue(): BinaryValue {
            val fields = linkedMapOf<String, BinaryValue>(
                "name" to BinaryValue.ofString(name),
                "required" to BinaryValue.ofBoolean(required)
            )
            description?.let { fields["description"] = BinaryValue.ofString(it) }
            return BinaryValue.ofObject(fields)
        }

        companion object {
            fun fromBinaryValue(value: BinaryValue): Argument = Argument(
                name = value["name"]?.asString().orEmpty(),
                description = value["description"]?.asString(),
                required = value["required"]?.asBoolean() ?: false
            )
        }
    }

    fun toBinaryValue(): BinaryValue {
        val fields = linkedMapOf<String, BinaryValue>(
            "name" to BinaryValue.ofString(name)
        )
        description?.let { fields["description"] = BinaryValue.ofString(it) }
        if (arguments.isNotEmpty()) {
            fields["arguments"] = BinaryValue.ofArray(arguments.map { it.toBinaryValue() })
        }
        return BinaryValue.ofObject(fields)
    }

    companion object {
        fun fromBinaryValue(value: BinaryValue): McpPromptInfo {
            val name = value["name"]?.asString()?.takeIf { it.isNotBlank() }
                ?: throw McpException(
                    message = "MCP prompt descriptor missing 'name'",
                    rpcCode = McpProtocolConstants.ERROR_INTERNAL
                )
            val args = value["arguments"]?.takeIf { it.isArray }?.arrayElements
                ?.map { Argument.fromBinaryValue(it) }
                .orEmpty()
            return McpPromptInfo(
                name = name,
                description = value["description"]?.asString(),
                arguments = args
            )
        }
    }
}
