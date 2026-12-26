package com.nexustools.knode.aitooling.mcp

import com.nexustools.knode.aitooling.tools.ContextualToolRegistry
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.CancellationException

/**
 * MCP JSON-RPC server exposing a [ContextualToolRegistry] along with optional registered
 * resources and prompts over any [McpTransport] or stateless [handleMessage] dispatch.
 */
class McpServer<TContext>(
    private val toolRegistry: ContextualToolRegistry<TContext>,
    private val contextProvider: () -> TContext,
    private val serverName: String = "knode-mcp-server",
    private val serverVersion: String = "2.0.0",
    private val instructions: String? = null
) : AutoCloseable {
    private class RegisteredResource(
        val info: McpResourceInfo,
        val reader: suspend (String) -> List<McpResourceContent>
    )

    private class RegisteredPrompt(
        val info: McpPromptInfo,
        val getter: suspend (Map<String, String>) -> McpPromptResult
    )

    private val registryLock = KNodePlatformLock()
    private val resources = LinkedHashMap<String, RegisteredResource>()
    private val prompts = LinkedHashMap<String, RegisteredPrompt>()
    private var closed = false
    var isInitialized: Boolean = false
        private set

    fun registerResource(
        info: McpResourceInfo,
        reader: suspend (uri: String) -> List<McpResourceContent>
    ) {
        registryLock.withLock {
            resources[info.uri] = RegisteredResource(info, reader)
        }
    }

    fun unregisterResource(uri: String) {
        registryLock.withLock {
            resources.remove(uri)
        }
    }

    fun registerPrompt(
        info: McpPromptInfo,
        getter: suspend (arguments: Map<String, String>) -> McpPromptResult
    ) {
        registryLock.withLock {
            prompts[info.name] = RegisteredPrompt(info, getter)
        }
    }

    fun unregisterPrompt(name: String) {
        registryLock.withLock {
            prompts.remove(name)
        }
    }

    suspend fun serve(transport: McpTransport) {
        while (!registryLock.withLock { closed }) {
            val message = transport.receive() ?: break
            val reply = handleMessage(message)
            if (reply != null) {
                transport.send(reply)
            }
        }
    }

    suspend fun handleMessage(message: McpJsonRpcMessage): McpJsonRpcMessage? {
        return when (message) {
            is McpJsonRpcMessage.Notification -> {
                if (message.method == McpProtocolConstants.METHOD_NOTIFICATION_INITIALIZED) {
                    isInitialized = true
                }
                null
            }
            is McpJsonRpcMessage.Response -> null
            is McpJsonRpcMessage.Request -> handleRequest(message)
        }
    }

    private suspend fun handleRequest(req: McpJsonRpcMessage.Request): McpJsonRpcMessage.Response {
        return try {
            val result = when (req.method) {
                McpProtocolConstants.METHOD_INITIALIZE -> handleInitialize()
                McpProtocolConstants.METHOD_PING -> BinaryValue.ofObject(emptyMap())
                McpProtocolConstants.METHOD_TOOLS_LIST -> handleToolsList()
                McpProtocolConstants.METHOD_TOOLS_CALL -> handleToolsCall(req.params)
                McpProtocolConstants.METHOD_RESOURCES_LIST -> handleResourcesList()
                McpProtocolConstants.METHOD_RESOURCES_READ -> handleResourcesRead(req.params)
                McpProtocolConstants.METHOD_PROMPTS_LIST -> handlePromptsList()
                McpProtocolConstants.METHOD_PROMPTS_GET -> handlePromptsGet(req.params)
                else -> throw McpException(
                    message = "Method not found: ${req.method}",
                    rpcCode = McpProtocolConstants.ERROR_METHOD_NOT_FOUND
                )
            }
            McpJsonRpcMessage.Response(id = req.id, result = result)
        } catch (err: Throwable) {
            if (err is CancellationException) throw err
            val rpcCode = (err as? McpException)?.rpcCode ?: McpProtocolConstants.ERROR_INTERNAL
            val data = (err as? McpException)?.data
            McpJsonRpcMessage.Response(
                id = req.id,
                error = McpJsonRpcError(
                    code = rpcCode,
                    message = err.message ?: err.toString(),
                    data = data
                )
            )
        }
    }

    private fun handleInitialize(): BinaryValue {
        val (hasResources, hasPrompts) = registryLock.withLock {
            resources.isNotEmpty() to prompts.isNotEmpty()
        }
        val capabilities = McpServerCapabilities(
            hasTools = true,
            toolsListChanged = false,
            hasResources = hasResources,
            resourcesSubscribe = if (hasResources) false else null,
            resourcesListChanged = if (hasResources) false else null,
            hasPrompts = hasPrompts,
            promptsListChanged = if (hasPrompts) false else null
        )
        return McpInitializeResult(
            protocolVersion = McpProtocolConstants.PROTOCOL_VERSION,
            capabilities = capabilities,
            serverName = serverName,
            serverVersion = serverVersion,
            instructions = instructions
        ).toBinaryValue()
    }

    private fun handleToolsList(): BinaryValue {
        val ctx = contextProvider()
        val tools = toolRegistry.getActiveTools(ctx).map { tool ->
            val schema = tool.toOpenAiSchema()
            McpToolInfo(
                name = schema.function.name,
                description = schema.function.description,
                inputSchema = schema.function.parameters.toBinaryValue()
            ).toBinaryValue()
        }
        return BinaryValue.ofObject(mapOf("tools" to BinaryValue.ofArray(tools)))
    }

    private suspend fun handleToolsCall(params: BinaryValue?): BinaryValue {
        val toolName = params?.get("name")?.asString()?.takeIf { it.isNotBlank() }
            ?: throw McpException(
                message = "tools/call requires non-blank 'name'",
                rpcCode = McpProtocolConstants.ERROR_INVALID_PARAMS
            )
        val argsVal = params["arguments"]?.takeIf { !it.isNull } ?: BinaryValue.ofObject(emptyMap())
        if (!argsVal.isObject && !argsVal.isMap) {
            throw McpException(
                message = "tools/call 'arguments' must be a JSON object",
                rpcCode = McpProtocolConstants.ERROR_INVALID_PARAMS
            )
        }

        val ctx = contextProvider()
        val resolvedName = when {
            toolRegistry.getTool(toolName) != null -> toolName
            toolRegistry.getTool("@$toolName") != null -> "@$toolName"
            else -> throw McpException(
                message = "Unknown MCP tool '$toolName'",
                rpcCode = McpProtocolConstants.ERROR_INVALID_PARAMS
            )
        }

        return try {
            val result = toolRegistry.executeTool(resolvedName, ctx, argsVal)
            val text = when (result) {
                null -> "null"
                is String -> result
                is BinaryValue -> BinaryObjectCodec.valueToJson(result)
                else -> BinaryObjectCodec.encodeToJson(result)
            }
            val structured = when (result) {
                is BinaryValue -> if (result.isObject || result.isMap) result else null
                is Map<*, *> -> BinaryObjectCodec.toValue(result)
                else -> null
            }
            McpToolCallResult(
                content = listOf(
                    BinaryValue.ofObject(
                        linkedMapOf(
                            "type" to BinaryValue.ofString("text"),
                            "text" to BinaryValue.ofString(text)
                        )
                    )
                ),
                isError = false,
                structuredContent = structured
            ).toBinaryValue()
        } catch (err: Throwable) {
            if (err is CancellationException) throw err
            if (err is KNodeException && (err.code == "ERR_TOOL_NOT_FOUND" || err.code == "ERR_TOOL_UNAVAILABLE" || err.code == "ERR_MISSING_TOOL_ARG" || err.code == "ERR_INVALID_TOOL_ARGS")) {
                throw McpException(
                    message = err.message,
                    rpcCode = McpProtocolConstants.ERROR_INVALID_PARAMS,
                    cause = err
                )
            }
            McpToolCallResult.text(
                text = err.message ?: err.toString(),
                isError = true
            ).toBinaryValue()
        }
    }

    private fun handleResourcesList(): BinaryValue {
        val list = registryLock.withLock {
            resources.values.map { it.info.toBinaryValue() }
        }
        return BinaryValue.ofObject(mapOf("resources" to BinaryValue.ofArray(list)))
    }

    private suspend fun handleResourcesRead(params: BinaryValue?): BinaryValue {
        val uri = params?.get("uri")?.asString()?.takeIf { it.isNotBlank() }
            ?: throw McpException(
                message = "resources/read requires non-blank 'uri'",
                rpcCode = McpProtocolConstants.ERROR_INVALID_PARAMS
            )
        val entry = registryLock.withLock { resources[uri] }
            ?: throw McpException(
                message = "Unknown MCP resource '$uri'",
                rpcCode = McpProtocolConstants.ERROR_INVALID_PARAMS
            )
        val contents = entry.reader(uri)
        return BinaryValue.ofObject(
            mapOf("contents" to BinaryValue.ofArray(contents.map { it.toBinaryValue() }))
        )
    }

    private fun handlePromptsList(): BinaryValue {
        val list = registryLock.withLock {
            prompts.values.map { it.info.toBinaryValue() }
        }
        return BinaryValue.ofObject(mapOf("prompts" to BinaryValue.ofArray(list)))
    }

    private suspend fun handlePromptsGet(params: BinaryValue?): BinaryValue {
        val name = params?.get("name")?.asString()?.takeIf { it.isNotBlank() }
            ?: throw McpException(
                message = "prompts/get requires non-blank 'name'",
                rpcCode = McpProtocolConstants.ERROR_INVALID_PARAMS
            )
        val entry = registryLock.withLock { prompts[name] }
            ?: throw McpException(
                message = "Unknown MCP prompt '$name'",
                rpcCode = McpProtocolConstants.ERROR_INVALID_PARAMS
            )
        val argsMap = LinkedHashMap<String, String>()
        val rawArgs = params["arguments"]
        if (rawArgs != null && (rawArgs.isObject || rawArgs.isMap)) {
            for ((k, v) in rawArgs.mapEntries) {
                argsMap[k] = v.asString().orEmpty()
            }
        }
        return entry.getter(argsMap).toBinaryValue()
    }

    override fun close() {
        registryLock.withLock {
            closed = true
        }
    }
}
