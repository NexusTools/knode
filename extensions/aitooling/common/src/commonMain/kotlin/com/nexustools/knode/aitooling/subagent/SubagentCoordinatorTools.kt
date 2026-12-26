package com.nexustools.knode.aitooling.subagent

import com.nexustools.knode.aitooling.orchestrator.OrchestratorExecutorMode
import com.nexustools.knode.aitooling.orchestrator.OrchestratorThinkingLevel
import com.nexustools.knode.aitooling.tools.AiToolCategory
import com.nexustools.knode.aitooling.tools.ContextualToolRegistry
import com.nexustools.knode.aitooling.tools.OpenAiToolFunctionParameters
import com.nexustools.knode.aitooling.tools.Tool
import com.nexustools.knode.aitooling.tools.ToolContextRule
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.exception.KNodeException

/**
 * Provides coordinator tools (`define_subagent`, `invoke_subagent`, `send_message`, and
 * `manage_subagents`) registered into a [ContextualToolRegistry].
 */
class SubagentCoordinatorTools<TContext>(
    private val manager: SubagentSessionManager<TContext>,
    private val registry: SubagentRegistry = SubagentRegistry
) {
    fun registerAll(toolRegistry: ContextualToolRegistry<TContext>) {
        for (tool in createTools()) {
            toolRegistry.registerTool(
                tool,
                ToolContextRule(
                    category = AiToolCategory.AGENT,
                    icon = "🤖"
                )
            )
        }
    }

    fun createTools(): List<Tool<TContext>> = listOf(
        createDefineSubagentTool(),
        createInvokeSubagentTool(),
        createSendMessageTool(),
        createManageSubagentsTool()
    )

    private fun createDefineSubagentTool(): Tool<TContext> = Tool(
        name = TOOL_DEFINE_SUBAGENT,
        description = "Register or update a SubagentDefinition in SubagentRegistry.",
        jsonSchema = OpenAiToolFunctionParameters(
            properties = linkedMapOf(
                "typeName" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string"))),
                "description" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string"))),
                "systemPrompt" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string"))),
                "readOnly" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("boolean"))),
                "allowedTools" to BinaryValue.ofObject(
                    mapOf(
                        "type" to BinaryValue.ofString("array"),
                        "items" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string")))
                    )
                ),
                "allowNestedSubagents" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("boolean")))
            ),
            required = listOf("typeName", "description")
        ).toBinaryValue(),
        executor = { args, _ ->
            val typeName = args["typeName"]?.asString()?.trim().orEmpty()
            val description = args["description"]?.asString()?.trim().orEmpty()
            val systemPrompt = args["systemPrompt"]?.asString().orEmpty()
            val readOnly = args["readOnly"]?.asBoolean() ?: false
            val allowNested = args["allowNestedSubagents"]?.asBoolean() ?: false
            val allowedTools = args["allowedTools"]
                ?.takeIf { it.isArray }
                ?.arrayElements
                ?.mapNotNull { it.asString()?.trim()?.takeIf { s -> s.isNotEmpty() } }
                ?.toSet()
                ?: emptySet()

            val def = SubagentDefinition(
                typeName = typeName,
                description = description,
                systemPrompt = systemPrompt,
                readOnly = readOnly,
                allowedTools = allowedTools,
                allowNestedSubagents = allowNested
            )
            registry.register(def)
            BinaryObjectCodec.valueToJson(
                BinaryValue.ofObject(
                    linkedMapOf(
                        "ok" to BinaryValue.ofBoolean(true),
                        "typeName" to BinaryValue.ofString(def.typeName.trim().lowercase()),
                        "readOnly" to BinaryValue.ofBoolean(def.readOnly),
                        "allowNestedSubagents" to BinaryValue.ofBoolean(def.allowNestedSubagents)
                    )
                )
            )
        }
    )

    private fun createInvokeSubagentTool(): Tool<TContext> = Tool(
        name = TOOL_INVOKE_SUBAGENT,
        description = "Spawn a subagent instance of a registered typeName with optional executor, thinking level, mode, and workspaceMode.",
        jsonSchema = OpenAiToolFunctionParameters(
            properties = linkedMapOf(
                "typeName" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string"))),
                "task" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string"))),
                "parentConversationId" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string"))),
                "executorId" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string"))),
                "thinkingLevel" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string"))),
                "executorMode" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string"))),
                "workspaceMode" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string"))),
                "role" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string"))),
                "keepAlive" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("boolean")))
            ),
            required = listOf("typeName", "task")
        ).toBinaryValue(),
        executor = { args, _ ->
            val typeName = args["typeName"]?.asString().orEmpty()
            val task = args["task"]?.asString().orEmpty()
            val parentId = args["parentConversationId"]?.asString()?.trim()?.takeIf { it.isNotEmpty() }
                ?: manager.rootConversationId
            val executorId = args["executorId"]?.asString()?.trim()?.takeIf { it.isNotEmpty() }
                ?: SubagentSessionManager.EXECUTOR_INHERIT
            val thinkingLevel = args["thinkingLevel"]?.asString()?.let {
                OrchestratorThinkingLevel.fromWireValue(it)
            }
            val executorMode = args["executorMode"]?.asString()?.trim()?.takeIf { it.isNotEmpty() }
                ?: OrchestratorExecutorMode.DEFAULT_PROGRAMMER_MODE_ID
            val wsRaw = args["workspaceMode"]?.asString()?.trim()?.uppercase().orEmpty()
            val workspaceMode = SubagentWorkspaceMode.entries.firstOrNull { it.name == wsRaw }
                ?: SubagentWorkspaceMode.INHERIT
            val role = args["role"]?.asString()
            val keepAlive = args["keepAlive"]?.asBoolean() ?: true

            val instance = manager.invokeSubagent(
                typeName = typeName,
                task = task,
                parentConversationId = parentId,
                executorId = executorId,
                thinkingLevel = thinkingLevel,
                executorMode = executorMode,
                workspaceMode = workspaceMode,
                role = role,
                keepAlive = keepAlive
            )
            BinaryObjectCodec.valueToJson(
                BinaryValue.ofObject(
                    linkedMapOf(
                        "ok" to BinaryValue.ofBoolean(true),
                        "conversationId" to BinaryValue.ofString(instance.conversationId),
                        "parentConversationId" to BinaryValue.ofString(instance.parentConversationId),
                        "typeName" to BinaryValue.ofString(instance.typeName),
                        "state" to BinaryValue.ofString(instance.state.name),
                        "executorId" to BinaryValue.ofString(instance.executorId),
                        "thinkingLevel" to BinaryValue.ofString(instance.thinkingLevel.wireValue),
                        "executorMode" to BinaryValue.ofString(instance.executorMode),
                        "workspaceMode" to BinaryValue.ofString(instance.workspaceMode.name)
                    )
                )
            )
        }
    )

    private fun createSendMessageTool(): Tool<TContext> = Tool(
        name = TOOL_SEND_MESSAGE,
        description = "Send an asynchronous reactive message to a subagent or parent conversation.",
        jsonSchema = OpenAiToolFunctionParameters(
            properties = linkedMapOf(
                "recipientId" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string"))),
                "content" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string"))),
                "senderId" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string"))),
                "kind" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string")))
            ),
            required = listOf("recipientId", "content")
        ).toBinaryValue(),
        executor = { args, _ ->
            val recipientId = args["recipientId"]?.asString().orEmpty()
            val content = args["content"]?.asString().orEmpty()
            val senderId = args["senderId"]?.asString()?.trim()?.takeIf { it.isNotEmpty() }
                ?: manager.rootConversationId
            val kindRaw = args["kind"]?.asString()?.trim()?.uppercase().orEmpty()
            val kind = AgentMessageKind.entries.firstOrNull { it.name == kindRaw } ?: AgentMessageKind.MESSAGE

            val msg = manager.sendMessage(
                recipientId = recipientId,
                content = content,
                senderId = senderId,
                kind = kind
            )
            BinaryObjectCodec.valueToJson(
                BinaryValue.ofObject(
                    linkedMapOf(
                        "ok" to BinaryValue.ofBoolean(true),
                        "id" to BinaryValue.ofString(msg.id),
                        "senderId" to BinaryValue.ofString(msg.senderId),
                        "recipientId" to BinaryValue.ofString(msg.recipientId),
                        "kind" to BinaryValue.ofString(msg.kind.name),
                        "timestampMs" to BinaryValue.ofLong(msg.timestampMs)
                    )
                )
            )
        }
    )

    private fun createManageSubagentsTool(): Tool<TContext> = Tool(
        name = TOOL_MANAGE_SUBAGENTS,
        description = "List active/completed subagent instances or kill one or all subagent conversations.",
        jsonSchema = OpenAiToolFunctionParameters(
            properties = linkedMapOf(
                "action" to BinaryValue.ofObject(
                    mapOf(
                        "type" to BinaryValue.ofString("string"),
                        "enum" to BinaryValue.ofArray(
                            listOf("list", "kill", "kill_all").map { BinaryValue.ofString(it) }
                        )
                    )
                ),
                "conversationId" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string")))
            ),
            required = listOf("action")
        ).toBinaryValue(),
        executor = { args, _ ->
            val action = args["action"]?.asString()?.trim()?.lowercase().orEmpty()
            when (action) {
                "list" -> {
                    val items = manager.listInstances().map { inst ->
                        BinaryValue.ofObject(
                            linkedMapOf(
                                "conversationId" to BinaryValue.ofString(inst.conversationId),
                                "parentConversationId" to BinaryValue.ofString(inst.parentConversationId),
                                "typeName" to BinaryValue.ofString(inst.typeName),
                                "role" to BinaryValue.ofString(inst.role),
                                "state" to BinaryValue.ofString(inst.state.name),
                                "executorId" to BinaryValue.ofString(inst.executorId),
                                "thinkingLevel" to BinaryValue.ofString(inst.thinkingLevel.wireValue),
                                "executorMode" to BinaryValue.ofString(inst.executorMode),
                                "workspaceMode" to BinaryValue.ofString(inst.workspaceMode.name),
                                "transcriptCount" to BinaryValue.ofInt(inst.transcriptEntries.size)
                            )
                        )
                    }
                    BinaryObjectCodec.valueToJson(
                        BinaryValue.ofObject(
                            linkedMapOf(
                                "ok" to BinaryValue.ofBoolean(true),
                                "subagents" to BinaryValue.ofArray(items)
                            )
                        )
                    )
                }
                "kill" -> {
                    val convId = args["conversationId"]?.asString()?.trim().orEmpty()
                    if (convId.isEmpty()) {
                        throw KNodeException(
                            message = "manage_subagents action 'kill' requires non-blank 'conversationId'.",
                            code = "ERR_MISSING_TOOL_ARG"
                        )
                    }
                    val killed = manager.kill(convId)
                    BinaryObjectCodec.valueToJson(
                        BinaryValue.ofObject(
                            linkedMapOf(
                                "ok" to BinaryValue.ofBoolean(true),
                                "conversationId" to BinaryValue.ofString(convId),
                                "killed" to BinaryValue.ofBoolean(killed)
                            )
                        )
                    )
                }
                "kill_all" -> {
                    val count = manager.killAll()
                    BinaryObjectCodec.valueToJson(
                        BinaryValue.ofObject(
                            linkedMapOf(
                                "ok" to BinaryValue.ofBoolean(true),
                                "killedCount" to BinaryValue.ofInt(count)
                            )
                        )
                    )
                }
                else -> throw KNodeException(
                    message = "Unsupported manage_subagents action '$action'. Expected list, kill, or kill_all.",
                    code = "ERR_INVALID_TOOL_ARGS"
                )
            }
        }
    )

    companion object {
        const val TOOL_DEFINE_SUBAGENT: String = "define_subagent"
        const val TOOL_INVOKE_SUBAGENT: String = "invoke_subagent"
        const val TOOL_SEND_MESSAGE: String = "send_message"
        const val TOOL_MANAGE_SUBAGENTS: String = "manage_subagents"
    }
}
