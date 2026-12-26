package com.nexustools.knode.aitooling.mcp

import com.nexustools.knode.aitooling.tools.AbstractAiTool
import com.nexustools.knode.aitooling.tools.AiToolCategory
import com.nexustools.knode.aitooling.tools.OpenAiToolFunctionParameters
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.exception.KNodeException

/**
 * Bridges a remote [McpToolInfo] served by an [McpClient] into an [AbstractAiTool] so
 * `ContextualToolRegistry`, `AiLiveChatSession`, and `OrchestratorSessionEngine` can invoke
 * remote MCP tools seamlessly.
 */
class McpToolAdapter<TContext>(
    private val client: McpClient,
    private val toolInfo: McpToolInfo,
    override val category: AiToolCategory = AiToolCategory.SYSTEM,
    override val icon: String = "🔌"
) : AbstractAiTool<TContext>() {
    override val name: String = toolInfo.name
    override val description: String = toolInfo.description
    override val parameters: OpenAiToolFunctionParameters = OpenAiToolFunctionParameters(
        type = toolInfo.inputSchema["type"]?.asString()?.takeIf { it.isNotBlank() } ?: "object",
        properties = toolInfo.inputSchema["properties"]?.mapEntries ?: emptyMap(),
        required = toolInfo.inputSchema["required"]
            ?.takeIf { it.isArray }
            ?.arrayElements
            ?.mapNotNull { it.asString() }
            ?.takeIf { it.isNotEmpty() }
    )

    override fun getLiveStatusLabel(partialArgs: BinaryValue, rawArgsStr: String): String =
        "Calling MCP tool $name..."

    override fun getCompletedStatusLabel(args: BinaryValue, result: Any?): String =
        "Completed MCP tool $name"

    override suspend fun execute(context: TContext, args: BinaryValue): Any {
        val result = client.callTool(name = name, arguments = args)
        if (result.isError) {
            val errMsg = result.textContent().ifBlank { "Remote MCP tool returned an error" }
            throw KNodeException(
                message = "MCP tool '$name' failed: $errMsg",
                code = "ERR_MCP_TOOL_FAILED"
            )
        }
        result.structuredContent?.let { return it }
        val text = result.textContent()
        if (text.isNotEmpty()) {
            return text
        }
        return result.toBinaryValue()
    }
}
