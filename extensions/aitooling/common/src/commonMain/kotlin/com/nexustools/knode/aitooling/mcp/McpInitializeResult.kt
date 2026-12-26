package com.nexustools.knode.aitooling.mcp

import com.nexustools.knode.codecs.BinaryValue

/**
 * Handshake result returned by an MCP server in response to `initialize`.
 */
data class McpInitializeResult(
    val protocolVersion: String,
    val capabilities: McpServerCapabilities,
    val serverName: String,
    val serverVersion: String,
    val instructions: String? = null
) {
    fun toBinaryValue(): BinaryValue {
        val fields = linkedMapOf<String, BinaryValue>(
            "protocolVersion" to BinaryValue.ofString(protocolVersion),
            "capabilities" to capabilities.toBinaryValue(),
            "serverInfo" to BinaryValue.ofObject(
                linkedMapOf(
                    "name" to BinaryValue.ofString(serverName),
                    "version" to BinaryValue.ofString(serverVersion)
                )
            )
        )
        instructions?.let { fields["instructions"] = BinaryValue.ofString(it) }
        return BinaryValue.ofObject(fields)
    }

    companion object {
        fun fromBinaryValue(value: BinaryValue): McpInitializeResult {
            val serverInfo = value["serverInfo"]
            return McpInitializeResult(
                protocolVersion = value["protocolVersion"]?.asString() ?: McpProtocolConstants.PROTOCOL_VERSION,
                capabilities = McpServerCapabilities.fromBinaryValue(value["capabilities"]),
                serverName = serverInfo?.get("name")?.asString() ?: "mcp-server",
                serverVersion = serverInfo?.get("version")?.asString() ?: "1.0.0",
                instructions = value["instructions"]?.asString()
            )
        }
    }
}
