package com.nexustools.knode.aitooling

import com.nexustools.knode.aitooling.orchestrator.OrchestratorClientResolver
import com.nexustools.knode.aitooling.orchestrator.OrchestratorComplexityTier
import com.nexustools.knode.aitooling.orchestrator.OrchestratorCostTier
import com.nexustools.knode.aitooling.orchestrator.OrchestratorExecutorSlot
import com.nexustools.knode.aitooling.orchestrator.OrchestratorLintDiagnostic
import com.nexustools.knode.aitooling.orchestrator.OrchestratorModelSlot
import com.nexustools.knode.aitooling.orchestrator.OrchestratorPlannerConfig
import com.nexustools.knode.aitooling.orchestrator.OrchestratorPolicy
import com.nexustools.knode.aitooling.orchestrator.OrchestratorPostEditLintHook
import com.nexustools.knode.aitooling.orchestrator.OrchestratorPostEditLintResult
import com.nexustools.knode.aitooling.orchestrator.OrchestratorProfile
import com.nexustools.knode.aitooling.orchestrator.OrchestratorThinkingLevel
import com.nexustools.knode.aitooling.providers.AbstractAiStreamClient
import com.nexustools.knode.aitooling.providers.AiChatMessage
import com.nexustools.knode.aitooling.providers.AiReasoningMode
import com.nexustools.knode.aitooling.providers.AiStreamClientHostContext
import com.nexustools.knode.aitooling.providers.AiStreamEvent
import com.nexustools.knode.aitooling.providers.AiToolCallDelta
import com.nexustools.knode.aitooling.providers.AiToolCallDeltaFunction
import com.nexustools.knode.aitooling.providers.MultiProviderClientConfig
import com.nexustools.knode.aitooling.subagent.AgentMessage
import com.nexustools.knode.aitooling.subagent.AgentMessageBus
import com.nexustools.knode.aitooling.subagent.AgentMessageKind
import com.nexustools.knode.aitooling.subagent.SubagentCoordinatorTools
import com.nexustools.knode.aitooling.subagent.SubagentDefinition
import com.nexustools.knode.aitooling.subagent.SubagentRegistry
import com.nexustools.knode.aitooling.subagent.SubagentSessionManager
import com.nexustools.knode.aitooling.subagent.SubagentState
import com.nexustools.knode.aitooling.subagent.SubagentWorkspaceMode
import com.nexustools.knode.aitooling.tools.AiToolCategory
import com.nexustools.knode.aitooling.tools.ContextualToolRegistry
import com.nexustools.knode.aitooling.tools.OpenAiToolFunctionParameters
import com.nexustools.knode.aitooling.tools.OpenAiToolSchema
import com.nexustools.knode.aitooling.tools.Tool
import com.nexustools.knode.aitooling.tools.ToolContextRule
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay

@JestSuite("SubagentCoordination")
val subagentCoordinationSuite: JestSuiteNode = jestSuite("SubagentCoordinationTest") {

    afterEach {
        SubagentRegistry.resetToDefaults()
    }

    it("SubagentRegistry pre-populates self and research and supports dynamic register/unregister") {
        val selfDef = SubagentRegistry.get("self")
        val researchDef = SubagentRegistry.get("research")
        expect(selfDef).toBeNotNull()
        expect(selfDef?.readOnly).toBe(false)
        expect(selfDef?.allowNestedSubagents).toBe(true)
        expect(researchDef).toBeNotNull()
        expect(researchDef?.readOnly).toBe(true)
        expect(researchDef?.allowNestedSubagents).toBe(false)

        SubagentRegistry.register(
            SubagentDefinition(
                typeName = "reviewer",
                description = "Code reviewer",
                systemPrompt = "Review PRs",
                readOnly = true
            )
        )
        expect(SubagentRegistry.get("reviewer")?.description).toBe("Code reviewer")
        expect(SubagentRegistry.unregister("reviewer")).toBeNotNull()
        expect(SubagentRegistry.get("reviewer")).toBeNull()

        var badErr: KNodeException? = null
        try {
            SubagentRegistry.register(SubagentDefinition("   ", "Blank"))
        } catch (err: KNodeException) {
            badErr = err
        }
        expect(badErr?.code).toBe("ERR_INVALID_SUBAGENT_DEF")
    }

    it("AgentMessageBus delivers messages reactively without polling and triggers immediate subscriber wakeups", timeoutMs = 10_000L) {
        val bus = AgentMessageBus()
        val wokeUp = CompletableDeferred<AgentMessage>()
        val unsub = bus.subscribe("coordinator") { msg ->
            wokeUp.complete(msg)
        }

        val sent = bus.send("subagent_1", "coordinator", "Done researching", AgentMessageKind.REPLY)
        val received = wokeUp.await()
        expect(received.id).toBe(sent.id)
        expect(received.content).toBe("Done researching")
        expect(bus.historyFor("coordinator").size).toBe(1)

        unsub()
        bus.clear()
    }

    it("SubagentSessionManager spawns subagents, enforces readOnly/lint hooks, resumes IDLE on sendMessage, and cascades kill/killAll", timeoutMs = 15_000L) {
        var writesCount = 0
        val registry = ContextualToolRegistry<Unit>().apply {
            registerTool(
                Tool(
                    name = "read_file",
                    description = "Read file",
                    jsonSchema = OpenAiToolFunctionParameters(
                        properties = mapOf("path" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string"))))
                    ).toBinaryValue(),
                    executor = { args, _ -> "body:${args["path"]?.asString()}" }
                ),
                rule = ToolContextRule(category = AiToolCategory.INSPECT)
            )
            registerTool(
                Tool(
                    name = "write_file",
                    description = "Write file",
                    jsonSchema = OpenAiToolFunctionParameters(
                        properties = mapOf("path" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string"))))
                    ).toBinaryValue(),
                    executor = { args, _ ->
                        writesCount++
                        "wrote:${args["path"]?.asString()}"
                    }
                ),
                rule = ToolContextRule(category = AiToolCategory.FILE)
            )
        }

        val profile = OrchestratorProfile(
            planner = OrchestratorPlannerConfig("openai", modelId = "gpt-5.4"),
            executorPool = listOf(
                OrchestratorExecutorSlot(
                    executorId = "fast_slot",
                    displayName = "Fast Slot",
                    providerType = "openai",
                    modelId = "gpt-5.4-mini",
                    routingDescription = "Fast executor",
                    complexityTier = OrchestratorComplexityTier.STANDARD,
                    costTier = OrchestratorCostTier.LOW,
                    supportedThinkingLevels = listOf(OrchestratorThinkingLevel.NONE, OrchestratorThinkingLevel.LOW)
                )
            ),
            policy = OrchestratorPolicy(requireCleanLintBeforeComplete = false)
        )

        val resolver = object : OrchestratorClientResolver {
            override suspend fun resolveClient(
                slot: OrchestratorModelSlot,
                thinkingLevel: OrchestratorThinkingLevel,
                systemPrompt: String,
                toolsSchema: List<OpenAiToolSchema>
            ): AbstractAiStreamClient<*> {
                val hostCtx = object : AiStreamClientHostContext {
                    override fun getClientConfig(): MultiProviderClientConfig =
                        MultiProviderClientConfig(activeProvider = slot.providerType, aiModel = slot.modelId)
                }
                return object : AbstractAiStreamClient<AiStreamClientHostContext>(
                    state = hostCtx,
                    toolsSchemaGetter = { toolsSchema },
                    systemPromptBuilder = { _, _ -> systemPrompt }
                ) {
                    override suspend fun streamChatCompletion(
                        messages: List<AiChatMessage>,
                        reasoningMode: AiReasoningMode,
                        onEvent: suspend (AiStreamEvent) -> Unit,
                        signal: KNodeAbortSignal?
                    ) {
                        streamChatCompletionWithEffort(messages, reasoningMode, null, onEvent, signal)
                    }

                    override suspend fun streamChatCompletionWithEffort(
                        messages: List<AiChatMessage>,
                        reasoningMode: AiReasoningMode,
                        explicitEffortOverride: String?,
                        onEvent: suspend (AiStreamEvent) -> Unit,
                        signal: KNodeAbortSignal?
                    ) {
                        if (signal?.aborted == true) return
                        val lastUser = messages.lastOrNull { it.role == "user" }?.content.orEmpty()
                        val hasToolResult = messages.lastOrNull()?.role == "tool"
                        val toolNames = toolsSchema.map { it.function.name }

                        when {
                            "type='research'" in systemPrompt -> {
                                // Research subagent must only see read_file, NOT write_file
                                expect(toolNames.contains("read_file")).toBe(true)
                                expect(toolNames.contains("write_file")).toBe(false)
                                onEvent(AiStreamEvent.Delta(content = "Research result for: $lastUser"))
                                onEvent(AiStreamEvent.Done)
                            }
                            "sleep-forever" in lastUser -> {
                                delay(10_000)
                                onEvent(AiStreamEvent.Done)
                            }
                            !hasToolResult && "edit-now" in lastUser -> {
                                onEvent(
                                    AiStreamEvent.Delta(
                                        toolCalls = listOf(
                                            AiToolCallDelta(
                                                index = 0,
                                                id = "w1",
                                                function = AiToolCallDeltaFunction("write_file", """{"path":"src/A.kt"}""")
                                            )
                                        )
                                    )
                                )
                                onEvent(AiStreamEvent.Done)
                            }
                            hasToolResult -> {
                                val toolOutput = messages.last { it.role == "tool" }.content.orEmpty()
                                expect(toolOutput).toContain("lintFeedback")
                                expect(toolOutput).toContain("SYNTAX_ERR")
                                onEvent(AiStreamEvent.Delta(content = "Edited with lint feedback"))
                                onEvent(AiStreamEvent.Done)
                            }
                            else -> {
                                onEvent(AiStreamEvent.Delta(content = "Reply to: $lastUser"))
                                onEvent(AiStreamEvent.Done)
                            }
                        }
                    }
                }
            }
        }

        val lintHook = object : OrchestratorPostEditLintHook {
            override suspend fun onPostMutatingTool(
                toolName: String,
                args: BinaryValue,
                touchedPaths: List<String>
            ): OrchestratorPostEditLintResult = OrchestratorPostEditLintResult(
                clean = false,
                summary = "Syntax issue",
                diagnostics = listOf(
                    OrchestratorLintDiagnostic("src/A.kt", 1, 1, "error", "Syntax issue", "SYNTAX_ERR")
                )
            )

            override suspend fun checkWorkspaceClean(): OrchestratorPostEditLintResult =
                OrchestratorPostEditLintResult(clean = true)
        }

        val manager = SubagentSessionManager(
            profile = profile,
            state = Unit,
            toolRegistry = registry,
            clientResolver = resolver,
            defaultPostEditLintHook = lintHook,
            maxConcurrentSubagents = 3,
            maxSubagentDepth = 2
        )
        val coordTools = SubagentCoordinatorTools(manager)
        coordTools.registerAll(registry)

        // 1. Register & invoke via coordinator tools
        val defResult = BinaryObjectCodec.jsonToValue(
            registry.executeTool(
                SubagentCoordinatorTools.TOOL_DEFINE_SUBAGENT,
                Unit,
                BinaryValue.ofObject(
                    mapOf(
                        "typeName" to BinaryValue.ofString("coder"),
                        "description" to BinaryValue.ofString("Writes code"),
                        "allowNestedSubagents" to BinaryValue.ofBoolean(true)
                    )
                )
            ).toString()
        )
        expect(defResult["ok"]?.asBoolean()).toBe(true)

        val coderInst = manager.invokeSubagent(
            typeName = "coder",
            task = "edit-now",
            executorId = "fast_slot",
            thinkingLevel = OrchestratorThinkingLevel.HIGH, // clamped to LOW
            workspaceMode = SubagentWorkspaceMode.BRANCH
        )
        expect(coderInst.thinkingLevel).toBe(OrchestratorThinkingLevel.LOW)
        expect(coderInst.workspaceMode).toBe(SubagentWorkspaceMode.BRANCH)

        val settledCoder = manager.awaitSettled(coderInst.conversationId)
        expect(settledCoder.state).toBe(SubagentState.IDLE)
        expect(writesCount).toBe(1)
        expect(settledCoder.transcriptEntries.any { it.toolName == "write_file" }).toBe(true)

        // 2. Resume IDLE subagent cleanly via send_message
        val parentReplyWaiter = CompletableDeferred<AgentMessage>()
        val unsubParent = manager.messageBus.subscribe(manager.rootConversationId) { msg ->
            if (msg.senderId == coderInst.conversationId && "follow-up" in msg.content) {
                parentReplyWaiter.complete(msg)
            }
        }
        registry.executeTool(
            SubagentCoordinatorTools.TOOL_SEND_MESSAGE,
            Unit,
            BinaryValue.ofObject(
                mapOf(
                    "recipientId" to BinaryValue.ofString(coderInst.conversationId),
                    "content" to BinaryValue.ofString("follow-up task")
                )
            )
        )
        val resumeReply = parentReplyWaiter.await()
        expect(resumeReply.content).toContain("Reply to: follow-up task")
        unsubParent()
        manager.awaitSettled(coderInst.conversationId)

        // 3. Read-only research subagent nested under coder (depth=2)
        val researchInst = manager.invokeSubagent(
            typeName = "research",
            task = "inspect workspace",
            parentConversationId = coderInst.conversationId,
            executorId = SubagentSessionManager.EXECUTOR_INHERIT
        )
        expect(researchInst.depth).toBe(2)
        expect(researchInst.executorId).toBe("fast_slot")
        val settledResearch = manager.awaitSettled(researchInst.conversationId)
        expect(settledResearch.state).toBe(SubagentState.IDLE)

        // Research has allowNestedSubagents=false -> spawning child fails fast
        var nestedErr: KNodeException? = null
        try {
            manager.invokeSubagent("research", "too deep", parentConversationId = researchInst.conversationId)
        } catch (err: KNodeException) {
            nestedErr = err
        }
        expect(nestedErr?.code).toBe("ERR_NESTED_SUBAGENT_FORBIDDEN")

        // 4. Concurrency limit enforcement (maxConcurrentSubagents=3, currently 2 live)
        val sleeper = manager.invokeSubagent("self", "sleep-forever")
        var limitErr: KNodeException? = null
        try {
            manager.invokeSubagent("self", "overflow")
        } catch (err: KNodeException) {
            limitErr = err
        }
        expect(limitErr?.code).toBe("ERR_SUBAGENT_CONCURRENCY_LIMIT")

        // 5. Cascading kill of coder also kills its child researchInst
        expect(manager.kill(coderInst.conversationId)).toBe(true)
        expect(coderInst.state).toBe(SubagentState.KILLED)
        expect(researchInst.state).toBe(SubagentState.KILLED)
        expect(coderInst.abortController.signal.aborted).toBe(true)
        expect(researchInst.abortController.signal.aborted).toBe(true)

        // 6. manage_subagents list & kill_all
        val listJson = registry.executeTool(
            SubagentCoordinatorTools.TOOL_MANAGE_SUBAGENTS,
            Unit,
            BinaryValue.ofObject(mapOf("action" to BinaryValue.ofString("list")))
        ).toString()
        val listVal = BinaryObjectCodec.jsonToValue(listJson)
        expect(listVal["subagents"]?.arrayElements?.size).toBe(3)

        val killAllJson = registry.executeTool(
            SubagentCoordinatorTools.TOOL_MANAGE_SUBAGENTS,
            Unit,
            BinaryValue.ofObject(mapOf("action" to BinaryValue.ofString("kill_all")))
        ).toString()
        expect(BinaryObjectCodec.jsonToValue(killAllJson)["killedCount"]?.asInt()).toBe(1)
        expect(sleeper.state).toBe(SubagentState.KILLED)
    }
}
