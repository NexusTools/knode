package com.nexustools.knode.aitooling

import com.nexustools.knode.aitooling.mcp.McpClient
import com.nexustools.knode.aitooling.mcp.McpException
import com.nexustools.knode.aitooling.mcp.McpInMemoryTransport
import com.nexustools.knode.aitooling.mcp.McpJsonRpcCodec
import com.nexustools.knode.aitooling.mcp.McpJsonRpcError
import com.nexustools.knode.aitooling.mcp.McpJsonRpcMessage
import com.nexustools.knode.aitooling.mcp.McpLineStreamTransport
import com.nexustools.knode.aitooling.mcp.McpPromptInfo
import com.nexustools.knode.aitooling.mcp.McpPromptResult
import com.nexustools.knode.aitooling.mcp.McpProtocolConstants
import com.nexustools.knode.aitooling.mcp.McpResourceContent
import com.nexustools.knode.aitooling.mcp.McpResourceInfo
import com.nexustools.knode.aitooling.mcp.McpServer
import com.nexustools.knode.aitooling.mcp.McpStreamableHttpTransport
import com.nexustools.knode.aitooling.mcp.McpToolAdapter
import com.nexustools.knode.aitooling.tools.AbstractAiTool
import com.nexustools.knode.aitooling.tools.AiToolCategory
import com.nexustools.knode.aitooling.tools.ContextualToolRegistry
import com.nexustools.knode.aitooling.tools.OpenAiToolFunctionParameters
import com.nexustools.knode.aitooling.tools.Tool
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.modules.fetch.FetchHeaders
import com.nexustools.knode.modules.stream.PassThrough
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

private class MultiplyTool : AbstractAiTool<Unit>() {
    override val name: String = "multiply"
    override val category: AiToolCategory = AiToolCategory.CODE
    override val icon: String = "✖️"
    override val description: String = "Multiplies two integers"
    override val parameters: OpenAiToolFunctionParameters = OpenAiToolFunctionParameters(
        properties = linkedMapOf(
            "a" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("integer"))),
            "b" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("integer")))
        ),
        required = listOf("a", "b")
    )

    override fun getLiveStatusLabel(partialArgs: BinaryValue, rawArgsStr: String): String =
        "Multiplying..."

    override fun getCompletedStatusLabel(args: BinaryValue, result: Any?): String =
        "Multiplied"

    override suspend fun execute(context: Unit, args: BinaryValue): Any {
        val a = args["a"]?.asInt() ?: throw KNodeException("Missing 'a'", code = "ERR_MISSING_TOOL_ARG")
        val b = args["b"]?.asInt() ?: throw KNodeException("Missing 'b'", code = "ERR_MISSING_TOOL_ARG")
        return mapOf("product" to (a * b))
    }
}

@JestSuite("McpClientServer")
val mcpClientServerSuite: JestSuiteNode = jestSuite("McpClientServerTest") {

    it("McpJsonRpcCodec encodes and decodes Request, Response, Error, and Notification frames") {
        val req = McpJsonRpcMessage.Request(
            id = "req-42",
            method = McpProtocolConstants.METHOD_TOOLS_CALL,
            params = BinaryValue.ofObject(mapOf("name" to BinaryValue.ofString("echo")))
        )
        val decodedReq = McpJsonRpcCodec.decode(McpJsonRpcCodec.encode(req)) as McpJsonRpcMessage.Request
        expect(decodedReq.method).toBe(McpProtocolConstants.METHOD_TOOLS_CALL)
        expect(decodedReq.id.asString()).toBe("req-42")
        expect(decodedReq.params?.get("name")?.asString()).toBe("echo")

        val errResp = McpJsonRpcMessage.Response(
            id = BinaryValue.ofInt64(7L),
            error = McpJsonRpcError(
                code = McpProtocolConstants.ERROR_INVALID_PARAMS,
                message = "Bad args",
                data = BinaryValue.ofString("details")
            )
        )
        val decodedErr = McpJsonRpcCodec.decode(McpJsonRpcCodec.encode(errResp)) as McpJsonRpcMessage.Response
        expect(decodedErr.id.asLong()).toBe(7L)
        expect(decodedErr.error?.code).toBe(McpProtocolConstants.ERROR_INVALID_PARAMS)
        expect(decodedErr.error?.data?.asString()).toBe("details")

        val notif = McpJsonRpcMessage.Notification(method = McpProtocolConstants.METHOD_NOTIFICATION_INITIALIZED)
        val decodedNotif = McpJsonRpcCodec.decode(McpJsonRpcCodec.encode(notif)) as McpJsonRpcMessage.Notification
        expect(decodedNotif.method).toBe(McpProtocolConstants.METHOD_NOTIFICATION_INITIALIZED)

        var badJsonErr: McpException? = null
        try {
            McpJsonRpcCodec.decode("{broken")
        } catch (err: McpException) {
            badJsonErr = err
        }
        expect(badJsonErr?.rpcCode).toBe(McpProtocolConstants.ERROR_PARSE)

        var badVersionErr: McpException? = null
        try {
            McpJsonRpcCodec.decode("""{"jsonrpc":"1.0","id":1,"method":"ping"}""")
        } catch (err: McpException) {
            badVersionErr = err
        }
        expect(badVersionErr?.rpcCode).toBe(McpProtocolConstants.ERROR_INVALID_REQUEST)
    }

    it("McpClient and McpServer complete handshake, tools, resources, prompts, errors, notifications, and McpToolAdapter", timeoutMs = 15_000L) {
        val serverRegistry = ContextualToolRegistry<Unit>(listOf(MultiplyTool()))
        serverRegistry.registerTool(
            Tool(
                name = "explode",
                description = "Always throws runtime failure",
                jsonSchema = OpenAiToolFunctionParameters().toBinaryValue(),
                executor = { _, _ -> throw IllegalStateException("disk full") }
            )
        )

        val server = McpServer(
            toolRegistry = serverRegistry,
            contextProvider = { Unit },
            serverName = "test-mcp",
            serverVersion = "1.2.3",
            instructions = "Use tools wisely"
        )
        server.registerResource(
            McpResourceInfo(
                uri = "memory://readme",
                name = "README",
                description = "Project readme",
                mimeType = "text/markdown"
            )
        ) { uri ->
            listOf(McpResourceContent(uri = uri, mimeType = "text/markdown", text = "# Hello MCP"))
        }
        server.registerPrompt(
            McpPromptInfo(
                name = "summarize",
                description = "Summarize topic",
                arguments = listOf(McpPromptInfo.Argument("topic", required = true))
            )
        ) { args ->
            McpPromptResult(
                description = "Summary prompt",
                messages = listOf(
                    McpPromptResult.Message(role = "user", text = "Summarize ${args["topic"] ?: "all"}")
                )
            )
        }

        val (clientTransport, serverTransport) = McpInMemoryTransport.createPair()
        val receivedNotifications = mutableListOf<McpJsonRpcMessage.Notification>()
        val firstNotif = CompletableDeferred<Unit>()
        val client = McpClient(
            transport = clientTransport,
            onNotification = { notif ->
                receivedNotifications.add(notif)
                firstNotif.complete(Unit)
            }
        )
        val serverScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val serverJob = serverScope.launch {
            server.serve(serverTransport)
        }

        try {
            val initResult = client.initialize(clientName = "jest-client", clientVersion = "1.0.0")
            expect(initResult.protocolVersion).toBe(McpProtocolConstants.PROTOCOL_VERSION)
            expect(initResult.serverName).toBe("test-mcp")
            expect(initResult.capabilities.hasTools).toBe(true)
            expect(initResult.capabilities.hasResources).toBe(true)
            expect(initResult.capabilities.hasPrompts).toBe(true)
            client.ping()

            val tools = client.listTools()
            expect(tools.map { it.name }.contains("multiply")).toBe(true)

            val multRes = client.callTool(
                name = "multiply",
                arguments = BinaryValue.ofObject(
                    mapOf("a" to BinaryValue.ofInt(6), "b" to BinaryValue.ofInt(7))
                )
            )
            expect(multRes.isError).toBe(false)
            expect(multRes.structuredContent?.get("product")?.asInt()).toBe(42)

            val runtimeErrRes = client.callTool("explode")
            expect(runtimeErrRes.isError).toBe(true)
            expect(runtimeErrRes.textContent()).toContain("disk full")

            var unknownMethodErr: McpException? = null
            try {
                client.request("custom/missing")
            } catch (err: McpException) {
                unknownMethodErr = err
            }
            expect(unknownMethodErr?.rpcCode).toBe(McpProtocolConstants.ERROR_METHOD_NOT_FOUND)

            var unknownToolErr: McpException? = null
            try {
                client.callTool("no_such_tool")
            } catch (err: McpException) {
                unknownToolErr = err
            }
            expect(unknownToolErr?.rpcCode).toBe(McpProtocolConstants.ERROR_INVALID_PARAMS)

            val resources = client.listResources()
            expect(resources.single().uri).toBe("memory://readme")
            val contents = client.readResource("memory://readme")
            expect(contents.single().text).toBe("# Hello MCP")

            val prompts = client.listPrompts()
            expect(prompts.single().name).toBe("summarize")
            val promptResult = client.getPrompt("summarize", mapOf("topic" to "knode"))
            expect(promptResult.messages.single().text).toBe("Summarize knode")

            // Server -> client notification correlation
            serverTransport.send(
                McpJsonRpcMessage.Notification(
                    method = "notifications/tools/list_changed",
                    params = BinaryValue.ofObject(emptyMap())
                )
            )
            firstNotif.await()
            expect(receivedNotifications.single().method).toBe("notifications/tools/list_changed")

            // McpToolAdapter inside a local ContextualToolRegistry
            val localRegistry = ContextualToolRegistry<Unit>()
            for (info in tools) {
                localRegistry.registerAiTool(McpToolAdapter(client = client, toolInfo = info))
            }
            val adaptedOk = localRegistry.executeTool(
                name = "multiply",
                context = Unit,
                args = BinaryValue.ofObject(mapOf("a" to BinaryValue.ofInt(3), "b" to BinaryValue.ofInt(9)))
            ) as BinaryValue
            expect(adaptedOk["product"]?.asInt()).toBe(27)

            var adaptedErr: KNodeException? = null
            try {
                localRegistry.executeTool(name = "explode", context = Unit)
            } catch (err: KNodeException) {
                adaptedErr = err
            }
            expect(adaptedErr?.code).toBe("ERR_MCP_TOOL_FAILED")

            // Pre-aborted signal cancels callTool cleanly
            val abortCtrl = KNodeAbortController().also { it.abort() }
            var abortErr: McpException? = null
            try {
                client.callTool("multiply", BinaryValue.ofObject(emptyMap()), signal = abortCtrl.signal)
            } catch (err: McpException) {
                abortErr = err
            }
            expect(abortErr?.code).toBe("ERR_ABORTED")
        } finally {
            client.close()
            server.close()
            serverTransport.close()
            serverJob.cancel()
            serverScope.cancel()
        }
    }

    it("McpLineStreamTransport exchanges newline-delimited JSON-RPC frames and skips blank lines", timeoutMs = 10_000L) {
        val inboundLines = Channel<String?>(Channel.UNLIMITED)
        val outboundLines = mutableListOf<String>()
        inboundLines.trySend("")
        inboundLines.trySend(
            McpJsonRpcCodec.encode(
                McpJsonRpcMessage.Response(
                    id = BinaryValue.ofInt64(1L),
                    result = BinaryValue.ofObject(mapOf("ok" to BinaryValue.ofBoolean(true)))
                )
            )
        )
        inboundLines.close()

        val transport = McpLineStreamTransport(
            readLine = { inboundLines.receiveCatching().getOrNull() },
            writeLine = { line -> outboundLines.add(line) }
        )
        transport.send(McpJsonRpcMessage.Request(id = 1L, method = McpProtocolConstants.METHOD_PING))
        expect(outboundLines.size).toBe(1)
        expect(outboundLines.single().contains('\n')).toBe(false)

        val msg = transport.receive() as McpJsonRpcMessage.Response
        expect(msg.result?.get("ok")?.asBoolean()).toBe(true)
        expect(transport.receive()).toBeNull()
        transport.close()
    }

    it("McpStreamableHttpTransport negotiates Mcp-Session-Id and parses JSON and SSE responses", timeoutMs = 10_000L) {
        var callCount = 0
        val mockFetch = ScriptedFetchModule { url, init ->
            expect(url).toBe("https://mcp.example.test/mcp")
            expect(init.headers["Accept"]).toBe("application/json, text/event-stream")
            callCount++
            val decoded = McpJsonRpcCodec.decode(init.body!!.toString())
            when (callCount) {
                1 -> {
                    val req = decoded as McpJsonRpcMessage.Request
                    expect(req.method).toBe(McpProtocolConstants.METHOD_INITIALIZE)
                    val reply = McpJsonRpcMessage.Response(
                        id = req.id,
                        result = BinaryValue.ofObject(
                            linkedMapOf(
                                "protocolVersion" to BinaryValue.ofString(McpProtocolConstants.PROTOCOL_VERSION),
                                "capabilities" to BinaryValue.ofObject(mapOf("tools" to BinaryValue.ofObject(emptyMap()))),
                                "serverInfo" to BinaryValue.ofObject(
                                    mapOf("name" to BinaryValue.ofString("http-mcp"), "version" to BinaryValue.ofString("1.0"))
                                )
                            )
                        )
                    )
                    ScriptedFetchResponse(
                        status = 200,
                        headers = FetchHeaders(
                            mapOf(
                                "Content-Type" to "application/json",
                                "Mcp-Session-Id" to "sess-abc-123"
                            )
                        ),
                        textPayload = McpJsonRpcCodec.encode(reply)
                    )
                }
                2 -> {
                    // notifications/initialized returns 202 Accepted with Mcp-Session-Id echoed
                    expect(init.headers["Mcp-Session-Id"]).toBe("sess-abc-123")
                    expect(decoded is McpJsonRpcMessage.Notification).toBe(true)
                    ScriptedFetchResponse(status = 202, textPayload = "")
                }
                3 -> {
                    expect(init.headers["Mcp-Session-Id"]).toBe("sess-abc-123")
                    val req = decoded as McpJsonRpcMessage.Request
                    val reply = McpJsonRpcMessage.Response(
                        id = req.id,
                        result = BinaryValue.ofObject(
                            mapOf(
                                "tools" to BinaryValue.ofArray(
                                    listOf(
                                        BinaryValue.ofObject(
                                            linkedMapOf(
                                                "name" to BinaryValue.ofString("multiply"),
                                                "description" to BinaryValue.ofString("Multiplies two integers"),
                                                "inputSchema" to BinaryValue.ofObject(
                                                    mapOf("type" to BinaryValue.ofString("object"))
                                                )
                                            )
                                        )
                                    )
                                )
                            )
                        )
                    )
                    val sseStream = PassThrough()
                    sseStream.write(KNodeBuffer.from("event: message\n"))
                    sseStream.write(KNodeBuffer.from("data: ${McpJsonRpcCodec.encode(reply)}\n\n"))
                    sseStream.end()
                    ScriptedFetchResponse(
                        status = 200,
                        headers = FetchHeaders(mapOf("Content-Type" to "text/event-stream")),
                        body = sseStream
                    )
                }
                else -> ScriptedFetchResponse(status = 500, textPayload = "internal failure")
            }
        }

        val httpTransport = McpStreamableHttpTransport(
            endpointUrl = "https://mcp.example.test/mcp",
            headers = mapOf("Authorization" to "Bearer secret"),
            fetchModule = mockFetch
        )
        val client = McpClient(httpTransport)
        try {
            val initRes = client.initialize()
            expect(initRes.serverName).toBe("http-mcp")
            expect(httpTransport.sessionId).toBe("sess-abc-123")

            val tools = client.listTools()
            expect(tools.single().name).toBe("multiply")

            var httpErr: McpException? = null
            try {
                client.ping()
            } catch (err: McpException) {
                httpErr = err
            }
            expect(httpErr?.message).toContain("HTTP 500")
        } finally {
            client.close()
        }

        // Stateless handleMessage dispatch verification
        val statelessServer = McpServer(
            toolRegistry = ContextualToolRegistry<Unit>(listOf(MultiplyTool())),
            contextProvider = { Unit },
            serverName = "stateless-mcp"
        )
        val pingReply = statelessServer.handleMessage(
            McpJsonRpcMessage.Request(id = "p1", method = McpProtocolConstants.METHOD_PING)
        ) as McpJsonRpcMessage.Response
        expect(pingReply.error).toBeNull()
        expect(pingReply.id.asString()).toBe("p1")
        statelessServer.close()
    }
}
