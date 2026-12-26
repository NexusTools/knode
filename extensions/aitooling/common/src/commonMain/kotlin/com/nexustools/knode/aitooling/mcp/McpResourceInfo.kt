package com.nexustools.knode.aitooling.mcp

import com.nexustools.knode.codecs.BinaryValue

/**
 * MCP resource descriptor returned by `resources/list`.
 */
data class McpResourceInfo(
    val uri: String,
    val name: String,
    val description: String? = null,
    val mimeType: String? = null
) {
    fun toBinaryValue(): BinaryValue {
        val fields = linkedMapOf<String, BinaryValue>(
            "uri" to BinaryValue.ofString(uri),
            "name" to BinaryValue.ofString(name)
        )
        description?.let { fields["description"] = BinaryValue.ofString(it) }
        mimeType?.let { fields["mimeType"] = BinaryValue.ofString(it) }
        return BinaryValue.ofObject(fields)
    }

    companion object {
        fun fromBinaryValue(value: BinaryValue): McpResourceInfo {
            val uri = value["uri"]?.asString()?.takeIf { it.isNotBlank() }
                ?: throw McpException(
                    message = "MCP resource descriptor missing 'uri'",
                    rpcCode = McpProtocolConstants.ERROR_INTERNAL
                )
            val name = value["name"]?.asString() ?: uri
            return McpResourceInfo(
                uri = uri,
                name = name,
                description = value["description"]?.asString(),
                mimeType = value["mimeType"]?.asString()
            )
        }
    }
}
