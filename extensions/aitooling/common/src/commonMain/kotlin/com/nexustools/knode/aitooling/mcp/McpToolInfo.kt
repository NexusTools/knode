package com.nexustools.knode.aitooling.mcp

import com.nexustools.knode.codecs.BinaryValue

/**
 * MCP tool descriptor advertised in `tools/list`.
 */
data class McpToolInfo(
    val name: String,
    val description: String = "",
    val inputSchema: BinaryValue = BinaryValue.ofObject(
        linkedMapOf(
            "type" to BinaryValue.ofString("object"),
            "properties" to BinaryValue.ofObject(emptyMap())
        )
    )
) {
    fun toBinaryValue(): BinaryValue = BinaryValue.ofObject(
        linkedMapOf(
            "name" to BinaryValue.ofString(name),
            "description" to BinaryValue.ofString(description),
            "inputSchema" to inputSchema
        )
    )

    companion object {
        fun fromBinaryValue(value: BinaryValue): McpToolInfo {
            val name = value["name"]?.asString()?.takeIf { it.isNotBlank() }
                ?: throw McpException(
                    message = "MCP tool descriptor missing 'name'",
                    rpcCode = McpProtocolConstants.ERROR_INTERNAL
                )
            val description = value["description"]?.asString().orEmpty()
            val schema = value["inputSchema"]?.takeIf { it.isObject || it.isMap }
                ?: BinaryValue.ofObject(
                    linkedMapOf(
                        "type" to BinaryValue.ofString("object"),
                        "properties" to BinaryValue.ofObject(emptyMap())
                    )
                )
            return McpToolInfo(
                name = name,
                description = description,
                inputSchema = schema
            )
        }
    }
}
