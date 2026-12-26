package com.nexustools.knode.aitooling.mcp

/**
 * Protocol constants, JSON-RPC method names, and error codes for Model Context Protocol (MCP).
 */
object McpProtocolConstants {
    const val PROTOCOL_VERSION: String = "2025-03-26"
    const val JSON_RPC_VERSION: String = "2.0"

    const val METHOD_INITIALIZE: String = "initialize"
    const val METHOD_NOTIFICATION_INITIALIZED: String = "notifications/initialized"
    const val METHOD_TOOLS_LIST: String = "tools/list"
    const val METHOD_TOOLS_CALL: String = "tools/call"
    const val METHOD_RESOURCES_LIST: String = "resources/list"
    const val METHOD_RESOURCES_READ: String = "resources/read"
    const val METHOD_PROMPTS_LIST: String = "prompts/list"
    const val METHOD_PROMPTS_GET: String = "prompts/get"
    const val METHOD_PING: String = "ping"

    const val ERROR_PARSE: Int = -32700
    const val ERROR_INVALID_REQUEST: Int = -32600
    const val ERROR_METHOD_NOT_FOUND: Int = -32601
    const val ERROR_INVALID_PARAMS: Int = -32602
    const val ERROR_INTERNAL: Int = -32603
}
