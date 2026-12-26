package com.nexustools.knode.aitooling

import com.nexustools.knode.aitooling.orchestrator.OrchestratorClientResolver
import com.nexustools.knode.aitooling.orchestrator.OrchestratorComplexityTier
import com.nexustools.knode.aitooling.orchestrator.OrchestratorCostTier
import com.nexustools.knode.aitooling.orchestrator.OrchestratorExecutorCapabilities
import com.nexustools.knode.aitooling.orchestrator.OrchestratorExecutorMode
import com.nexustools.knode.aitooling.orchestrator.OrchestratorExecutorSlot
import com.nexustools.knode.aitooling.orchestrator.OrchestratorLintDiagnostic
import com.nexustools.knode.aitooling.orchestrator.OrchestratorModeRegistry
import com.nexustools.knode.aitooling.orchestrator.OrchestratorModelSlot
import com.nexustools.knode.aitooling.orchestrator.OrchestratorPermissionProfile
import com.nexustools.knode.aitooling.orchestrator.OrchestratorPhase
import com.nexustools.knode.aitooling.orchestrator.OrchestratorPlanApproval
import com.nexustools.knode.aitooling.orchestrator.OrchestratorPlanDecision
import com.nexustools.knode.aitooling.orchestrator.OrchestratorPlannerConfig
import com.nexustools.knode.aitooling.orchestrator.OrchestratorPolicy
import com.nexustools.knode.aitooling.orchestrator.OrchestratorPostEditLintHook
import com.nexustools.knode.aitooling.orchestrator.OrchestratorPostEditLintResult
import com.nexustools.knode.aitooling.orchestrator.OrchestratorProfile
import com.nexustools.knode.aitooling.orchestrator.OrchestratorProfileSchema
import com.nexustools.knode.aitooling.orchestrator.OrchestratorRunResult
import com.nexustools.knode.aitooling.orchestrator.OrchestratorSessionEngine
import com.nexustools.knode.aitooling.orchestrator.OrchestratorSessionListener
import com.nexustools.knode.aitooling.orchestrator.OrchestratorThinkingLevel
import com.nexustools.knode.aitooling.providers.AbstractAiStreamClient
import com.nexustools.knode.aitooling.providers.AiChatMessage
import com.nexustools.knode.aitooling.providers.AiReasoningMode
import com.nexustools.knode.aitooling.providers.AiStreamClientHostContext
import com.nexustools.knode.aitooling.providers.AiStreamEvent
import com.nexustools.knode.aitooling.providers.AiStreamRequestPayload
import com.nexustools.knode.aitooling.providers.AiToolCallDelta
import com.nexustools.knode.aitooling.providers.AiToolCallDeltaFunction
import com.nexustools.knode.aitooling.providers.MultiProviderClientConfig
import com.nexustools.knode.aitooling.tools.AiToolCategory
import com.nexustools.knode.aitooling.tools.ContextualToolRegistry
import com.nexustools.knode.aitooling.tools.OpenAiToolFunctionParameters
import com.nexustools.knode.aitooling.tools.OpenAiToolSchema
import com.nexustools.knode.aitooling.tools.Tool
import com.nexustools.knode.aitooling.tools.ToolContextRule
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.schema.SchemaRegistry
import kotlinx.coroutines.delay

private class OrchestratorCallRecord(
    val slot: OrchestratorModelSlot,
    val thinkingLevel: OrchestratorThinkingLevel,
    val systemPrompt: String,
    val toolsSchema: List<OpenAiToolSchema>,
    val payload: AiStreamRequestPayload
)

private class ScriptedOrchestratorResolver(
    private val availabilityMap: Map<String, Boolean> = emptyMap(),
    private val onTurn: suspend (
        record: OrchestratorCallRecord,
        turnIndex: Int,
        emit: suspend (AiStreamEvent) -> Unit
    ) -> Unit
) : OrchestratorClientResolver {
    private val callsLock = KNodePlatformLock()
    val calls = mutableListOf<OrchestratorCallRecord>()

    override suspend fun isExecutorAvailable(slot: OrchestratorExecutorSlot): Boolean =
        availabilityMap[slot.executorId] ?: slot.enabled

    override suspend fun resolveClient(
        slot: OrchestratorModelSlot,
        thinkingLevel: OrchestratorThinkingLevel,
        systemPrompt: String,
        toolsSchema: List<OpenAiToolSchema>
    ): AbstractAiStreamClient<*> {
        val hostCtx = object : AiStreamClientHostContext {
            override fun getClientConfig(): MultiProviderClientConfig = MultiProviderClientConfig(
                activeProvider = slot.providerType,
                aiModel = slot.modelId
            )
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
                val payload = buildRequestPayload(messages, reasoningMode, explicitEffortOverride)
                val rec = OrchestratorCallRecord(
                    slot = slot,
                    thinkingLevel = thinkingLevel,
                    systemPrompt = systemPrompt,
                    toolsSchema = toolsSchema,
                    payload = payload
                )
                val turnIndex = callsLock.withLock {
                    calls.add(rec)
                    calls.size
                }
                onTurn(rec, turnIndex, onEvent)
            }
        }
    }
}

private fun toolCallDelta(
    index: Int = 0,
    id: String,
    name: String,
    argsJson: String
): AiStreamEvent.Delta = AiStreamEvent.Delta(
    toolCalls = listOf(
        AiToolCallDelta(
            index = index,
            id = id,
            function = AiToolCallDeltaFunction(name = name, arguments = argsJson)
        )
    )
)

@JestSuite("OrchestratorSessionEngine")
val orchestratorSessionEngineSuite: JestSuiteNode = jestSuite("OrchestratorSessionEngineTest") {

    afterEach {
        OrchestratorModeRegistry.resetToDefaults()
    }

    it("PlannerConfig defaults to LOW (not NONE) and OrchestratorThinkingLevel maps cleanly") {
        val defaultPlanner = OrchestratorPlannerConfig(
            providerType = "openai",
            modelId = "gpt-5.4",
            supportedThinkingLevels = listOf(
                OrchestratorThinkingLevel.NONE,
                OrchestratorThinkingLevel.LOW,
                OrchestratorThinkingLevel.MEDIUM,
                OrchestratorThinkingLevel.HIGH
            )
        )
        expect(defaultPlanner.defaultStartingThinkingLevel).toBe(OrchestratorThinkingLevel.LOW)

        val noLowPlanner = OrchestratorPlannerConfig(
            providerType = "anthropic",
            modelId = "claude-5",
            supportedThinkingLevels = listOf(
                OrchestratorThinkingLevel.NONE,
                OrchestratorThinkingLevel.HIGH,
                OrchestratorThinkingLevel.MEDIUM
            )
        )
        expect(noLowPlanner.defaultStartingThinkingLevel).toBe(OrchestratorThinkingLevel.MEDIUM)

        val nonThinkingPlanner = OrchestratorPlannerConfig(
            providerType = "lmstudio",
            modelId = "tiny-qwen",
            supportedThinkingLevels = listOf(OrchestratorThinkingLevel.NONE)
        )
        expect(nonThinkingPlanner.defaultStartingThinkingLevel).toBe(OrchestratorThinkingLevel.NONE)

        expect(OrchestratorThinkingLevel.NONE.toAiReasoningMode()).toBe(AiReasoningMode.NONE)
        expect(OrchestratorThinkingLevel.LOW.toAiReasoningMode()).toBe(AiReasoningMode.LOW)
        expect(OrchestratorThinkingLevel.MEDIUM.toAiReasoningMode()).toBe(AiReasoningMode.MEDIUM)
        expect(OrchestratorThinkingLevel.HIGH.toAiReasoningMode()).toBe(AiReasoningMode.MAX)
        expect(OrchestratorThinkingLevel.MAX.toAiReasoningMode()).toBe(AiReasoningMode.MAX)
        expect(OrchestratorThinkingLevel.fromWireValue("xhigh")).toBe(OrchestratorThinkingLevel.MAX)
        expect(OrchestratorThinkingLevel.fromWireValue("high")).toBe(OrchestratorThinkingLevel.HIGH)
        expect(OrchestratorThinkingLevel.HIGH.rank < OrchestratorThinkingLevel.MAX.rank).toBe(true)
    }

    it("Planner starts at LOW, escalates via set_thinking_level, enforces read-only Plan Mode, and routes to trivial NONE or frontier HIGH executors", timeoutMs = 15_000L) {
        var writeExecuted = 0
        var readExecuted = 0
        val registry = ContextualToolRegistry<Unit>().apply {
            registerTool(
                Tool(
                    name = "read_file",
                    description = "Read file",
                    jsonSchema = OpenAiToolFunctionParameters(
                        properties = mapOf("path" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string"))))
                    ).toBinaryValue(),
                    executor = { args, _ ->
                        readExecuted++
                        "content:${args["path"]?.asString()}"
                    }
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
                    executor = { _, _ ->
                        writeExecuted++
                        "written"
                    }
                ),
                rule = ToolContextRule(category = AiToolCategory.FILE)
            )
        }

        val profile = OrchestratorProfile(
            id = "adaptive-routing",
            name = "Adaptive Routing",
            planner = OrchestratorPlannerConfig(
                providerType = "openai",
                modelId = "gpt-5.4",
                supportedThinkingLevels = listOf(
                    OrchestratorThinkingLevel.LOW,
                    OrchestratorThinkingLevel.MEDIUM,
                    OrchestratorThinkingLevel.HIGH
                )
            ),
            executorPool = listOf(
                OrchestratorExecutorSlot(
                    executorId = "local_fast",
                    displayName = "Local Fast",
                    providerType = "lmstudio",
                    modelId = "qwen-coder-7b",
                    routingDescription = "Trivial formatting and single-step local edits",
                    complexityTier = OrchestratorComplexityTier.TRIVIAL,
                    costTier = OrchestratorCostTier.LOCAL_FREE,
                    supportedThinkingLevels = listOf(OrchestratorThinkingLevel.NONE),
                    capabilities = OrchestratorExecutorCapabilities(
                        supportsToolCalling = false,
                        allowedPermissionProfiles = setOf(OrchestratorPermissionProfile.PROMPT_ONLY)
                    )
                ),
                OrchestratorExecutorSlot(
                    executorId = "frontier_heavy",
                    displayName = "Frontier Heavy",
                    providerType = "claude",
                    modelId = "claude-opus",
                    routingDescription = "Complex multi-file architecture & refactoring",
                    complexityTier = OrchestratorComplexityTier.FRONTIER,
                    costTier = OrchestratorCostTier.HIGH,
                    supportedThinkingLevels = listOf(OrchestratorThinkingLevel.MEDIUM, OrchestratorThinkingLevel.HIGH),
                    capabilities = OrchestratorExecutorCapabilities(
                        supportsToolCalling = true,
                        excludedPathPatterns = listOf("secrets/**")
                    )
                )
            )
        )

        // Scenario A: Trivial task routed to local_fast (NONE) after Planner refuses write_file
        val thinkingChanges = mutableListOf<Pair<OrchestratorThinkingLevel, OrchestratorThinkingLevel>>()
        val refusedTools = mutableListOf<String>()
        val listener = object : OrchestratorSessionListener {
            override fun onPlannerThinkingLevelChanged(
                oldLevel: OrchestratorThinkingLevel,
                newLevel: OrchestratorThinkingLevel,
                reason: String
            ) {
                thinkingChanges.add(oldLevel to newLevel)
            }

            override fun onToolEvent(
                role: String,
                toolCallId: String,
                toolName: String,
                status: String,
                args: BinaryValue?,
                result: Any?,
                errorMessage: String?
            ) {
                if (status == "REFUSED") refusedTools.add(toolName)
            }
        }

        var turn = 0
        val trivialResolver = ScriptedOrchestratorResolver { rec, _, emit ->
            turn++
            when (turn) {
                1 -> {
                    expect(rec.thinkingLevel).toBe(OrchestratorThinkingLevel.LOW)
                    expect(rec.payload.reasoningEffort).toBe("low")
                    expect(rec.systemPrompt).toContain("local_fast")
                    expect(rec.systemPrompt).toContain("frontier_heavy")
                    // Only read_file + set_thinking_level + exit_plan_mode exposed to Planner
                    val names = rec.toolsSchema.map { it.function.name }
                    expect(names.contains("read_file")).toBe(true)
                    expect(names.contains("write_file")).toBe(false)
                    // Planner attempts forbidden write_file -> engine must refuse
                    emit(toolCallDelta(id = "tc1", name = "write_file", argsJson = """{"path":"a.kt"}"""))
                    emit(AiStreamEvent.Done)
                }
                2 -> {
                    val toolReply = rec.payload.messages.last { it.role == "tool" }.content.orEmpty()
                    expect(toolReply).toContain("disabled in Plan Mode")
                    emit(toolCallDelta(id = "tc2", name = "read_file", argsJson = """{"path":"README.md"}"""))
                    emit(AiStreamEvent.Done)
                }
                3 -> {
                    emit(
                        toolCallDelta(
                            id = "tc3",
                            name = "exit_plan_mode",
                            argsJson = """{"plan":"Format hello world","executorId":"local_fast","executorThinkingLevel":"none","routingReason":"Trivial task","permissionProfile":"PROMPT_ONLY"}"""
                        )
                    )
                    emit(AiStreamEvent.Done)
                }
                else -> {
                    expect(rec.slot.modelId).toBe("qwen-coder-7b")
                    expect(rec.thinkingLevel).toBe(OrchestratorThinkingLevel.NONE)
                    expect(rec.payload.reasoningEffort).toBe("none")
                    expect(rec.toolsSchema.isEmpty()).toBe(true)
                    emit(AiStreamEvent.Delta(content = "Formatted locally!"))
                    emit(AiStreamEvent.Done)
                }
            }
        }

        val engine = OrchestratorSessionEngine(
            profile = profile,
            state = Unit,
            toolRegistry = registry,
            clientResolver = trivialResolver,
            listener = listener
        )
        val resA = engine.run("Say hello")
        expect(resA.phase).toBe(OrchestratorPhase.COMPLETED)
        expect(resA.finalResponse).toBe("Formatted locally!")
        expect(writeExecuted).toBe(0)
        expect(readExecuted).toBe(1)
        expect(refusedTools).toEqual(listOf("write_file"))
        expect(resA.planHistory.single().executorId).toBe("local_fast")

        // Scenario B: Planner escalates thinking to HIGH via set_thinking_level and routes to frontier_heavy at HIGH
        var turnB = 0
        val complexResolver = ScriptedOrchestratorResolver { rec, _, emit ->
            turnB++
            when (turnB) {
                1 -> {
                    expect(rec.thinkingLevel).toBe(OrchestratorThinkingLevel.LOW)
                    emit(
                        toolCallDelta(
                            id = "tc_think",
                            name = "set_thinking_level",
                            argsJson = """{"level":"high","reason":"Deep architecture analysis needed"}"""
                        )
                    )
                    emit(AiStreamEvent.Done)
                }
                2 -> {
                    expect(rec.thinkingLevel).toBe(OrchestratorThinkingLevel.HIGH)
                    expect(rec.payload.reasoningEffort).toBe("high")
                    emit(
                        toolCallDelta(
                            id = "tc_exit",
                            name = "exit_plan_mode",
                            argsJson = """{"plan":"Refactor module","executorId":"frontier_heavy","executorThinkingLevel":"high","routingReason":"Complex refactor","permissionProfile":"EDIT"}"""
                        )
                    )
                    emit(AiStreamEvent.Done)
                }
                else -> {
                    expect(rec.slot.modelId).toBe("claude-opus")
                    expect(rec.thinkingLevel).toBe(OrchestratorThinkingLevel.HIGH)
                    expect(rec.payload.reasoningEffort).toBe("high")
                    emit(AiStreamEvent.Delta(content = "Refactored with frontier_heavy!"))
                    emit(AiStreamEvent.Done)
                }
            }
        }
        val engineB = OrchestratorSessionEngine(
            profile = profile,
            state = Unit,
            toolRegistry = registry,
            clientResolver = complexResolver,
            listener = listener
        )
        val resB = engineB.run("Refactor architecture")
        expect(resB.phase).toBe(OrchestratorPhase.COMPLETED)
        expect(resB.plannerThinkingChanges).toBe(1)
        expect(thinkingChanges.single()).toEqual(OrchestratorThinkingLevel.LOW to OrchestratorThinkingLevel.HIGH)
        expect(resB.finalResponse).toBe("Refactored with frontier_heavy!")
    }

    it("handles request_plan_review hand-back, escalation to stronger executor, and consecutive identical tool-call stall detection", timeoutMs = 15_000L) {
        var readCount = 0
        val registry = ContextualToolRegistry<Unit>().apply {
            registerTool(
                Tool(
                    name = "read_file",
                    description = "Read file",
                    jsonSchema = OpenAiToolFunctionParameters(
                        properties = mapOf("path" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string"))))
                    ).toBinaryValue(),
                    executor = { _, _ ->
                        readCount++
                        "file-body"
                    }
                ),
                rule = ToolContextRule(category = AiToolCategory.INSPECT)
            )
        }

        val profile = OrchestratorProfile(
            planner = OrchestratorPlannerConfig(
                providerType = "openai",
                modelId = "gpt-5.4",
                supportedThinkingLevels = listOf(OrchestratorThinkingLevel.LOW, OrchestratorThinkingLevel.HIGH)
            ),
            executorPool = listOf(
                OrchestratorExecutorSlot(
                    executorId = "exec_weak",
                    displayName = "Weak Local",
                    providerType = "lmstudio",
                    modelId = "small-local",
                    routingDescription = "Cheap initial attempt",
                    complexityTier = OrchestratorComplexityTier.STANDARD,
                    costTier = OrchestratorCostTier.LOCAL_FREE,
                    supportedThinkingLevels = listOf(OrchestratorThinkingLevel.NONE, OrchestratorThinkingLevel.LOW)
                ),
                OrchestratorExecutorSlot(
                    executorId = "exec_strong",
                    displayName = "Strong Frontier",
                    providerType = "openai",
                    modelId = "gpt-5.4-pro",
                    routingDescription = "Hard bugs",
                    complexityTier = OrchestratorComplexityTier.FRONTIER,
                    costTier = OrchestratorCostTier.HIGH,
                    supportedThinkingLevels = listOf(OrchestratorThinkingLevel.HIGH, OrchestratorThinkingLevel.MAX)
                )
            ),
            policy = OrchestratorPolicy(consecutiveIdenticalToolCallLimit = 3)
        )

        // 1. Explicit request_plan_review -> PLAN_REVIEW (reset to LOW) -> escalate to exec_strong
        val phases = mutableListOf<OrchestratorPhase>()
        var reviewEvents = 0
        val listener = object : OrchestratorSessionListener {
            override fun onPhaseChanged(oldPhase: OrchestratorPhase, newPhase: OrchestratorPhase) {
                phases.add(newPhase)
            }
            override fun onPlanReviewRequested(summary: String, reason: String, needsDecision: Boolean) {
                reviewEvents++
            }
        }

        var step = 0
        val escalateResolver = ScriptedOrchestratorResolver { rec, _, emit ->
            step++
            when (step) {
                1 -> {
                    emit(toolCallDelta(id = "p1", name = "set_thinking_level", argsJson = """{"level":"high","reason":"Complex"}"""))
                    emit(AiStreamEvent.Done)
                }
                2 -> {
                    emit(toolCallDelta(id = "p2", name = "exit_plan_mode", argsJson = """{"plan":"Inspect bug","executorId":"exec_weak","executorThinkingLevel":"low","routingReason":"Try cheap first","permissionProfile":"READ_ONLY"}"""))
                    emit(AiStreamEvent.Done)
                }
                3 -> {
                    expect(rec.slot.modelId).toBe("small-local")
                    emit(toolCallDelta(id = "e1", name = "request_plan_review", argsJson = """{"summary":"Need deeper reasoning","reason":"Race condition across modules","needsDecision":true,"partialProgress":"Checked A.kt"}"""))
                    emit(AiStreamEvent.Done)
                }
                4 -> {
                    // Planner must be reset back to LOW on PLAN_REVIEW!
                    expect(rec.thinkingLevel).toBe(OrchestratorThinkingLevel.LOW)
                    emit(toolCallDelta(id = "p3", name = "exit_plan_mode", argsJson = """{"plan":"Fix race","executorId":"exec_strong","executorThinkingLevel":"max","routingReason":"Escalate","permissionProfile":"EDIT"}"""))
                    emit(AiStreamEvent.Done)
                }
                else -> {
                    expect(rec.slot.modelId).toBe("gpt-5.4-pro")
                    expect(rec.thinkingLevel).toBe(OrchestratorThinkingLevel.MAX)
                    emit(AiStreamEvent.Delta(content = "Fixed by exec_strong"))
                    emit(AiStreamEvent.Done)
                }
            }
        }

        val engine = OrchestratorSessionEngine(profile, Unit, registry, escalateResolver, listener)
        val res = engine.run("Fix subtle concurrency bug")
        expect(res.phase).toBe(OrchestratorPhase.COMPLETED)
        expect(res.finalResponse).toBe("Fixed by exec_strong")
        expect(res.planHistory.map { it.executorId }).toEqual(listOf("exec_weak", "exec_strong"))
        expect(reviewEvents).toBe(1)
        expect(phases.contains(OrchestratorPhase.PLAN_REVIEW)).toBe(true)

        // 2. Stall detection: identical tool call repeated 3 times auto-triggers PLAN_REVIEW without executing 3rd call
        readCount = 0
        var stallStep = 0
        val stallResolver = ScriptedOrchestratorResolver { rec, _, emit ->
            stallStep++
            when (stallStep) {
                1 -> {
                    emit(toolCallDelta(id = "s1", name = "exit_plan_mode", argsJson = """{"plan":"Read loop","executorId":"exec_weak","executorThinkingLevel":"none","routingReason":"test","permissionProfile":"READ_ONLY"}"""))
                    emit(AiStreamEvent.Done)
                }
                2, 3, 4 -> {
                    if (stallStep == 4) {
                        val lastToolContent = rec.payload.messages.last { it.role == "tool" }.content.orEmpty()
                        expect(lastToolContent).toContain("WARNING")
                    }
                    emit(toolCallDelta(id = "r$stallStep", name = "read_file", argsJson = """{"path":"loop.kt"}"""))
                    emit(AiStreamEvent.Done)
                }
                else -> {
                    val lastUser = rec.payload.messages.last { it.role == "user" }.content.orEmpty()
                    expect(lastUser).toContain("Stall detected")
                    emit(AiStreamEvent.Delta(content = "Recovered from stall"))
                    emit(AiStreamEvent.Done)
                }
            }
        }

        val stallEngine = OrchestratorSessionEngine(profile, Unit, registry, stallResolver)
        val stallRes = stallEngine.run("Read file")
        expect(stallRes.phase).toBe(OrchestratorPhase.COMPLETED)
        expect(stallRes.finalResponse).toBe("Recovered from stall")
        expect(readCount).toBe(2) // 1st & 2nd executed, 3rd intercepted at stallLimit=3!
    }

    it("enforces OrchestratorExecutorMode (programmer, hacanvas, plugin mode), parallel mixed-mode subTasks, approval overrides, excludedPathPatterns, cancellation, and Schema round-trip", timeoutMs = 15_000L) {
        // Register hacanvas + custom plugin mode
        val haCanvasMode = OrchestratorExecutorMode(
            id = OrchestratorExecutorMode.HACANVAS_MODE_ID,
            displayName = "HA Canvas",
            description = "Design and manipulate vector/canvas elements.",
            supportedTargets = setOf("hacanvas", "desktop"),
            allowedToolCategories = setOf(AiToolCategory.CANVAS, AiToolCategory.VECTOR),
            systemPromptAddon = "HACANVAS_MODE_ACTIVE",
            defaultPermissionProfile = OrchestratorPermissionProfile.EDIT,
            pluginId = "hacanvas-plugin"
        )
        val pluginAuditMode = OrchestratorExecutorMode(
            id = "security_audit",
            displayName = "Security Audit",
            description = "Plugin-registered read-only audit mode.",
            supportedTargets = setOf("ide"),
            allowedToolNames = setOf("read_code"),
            systemPromptAddon = "AUDIT_MODE_ACTIVE",
            defaultPermissionProfile = OrchestratorPermissionProfile.READ_ONLY,
            pluginId = "sec-plugin"
        )
        OrchestratorModeRegistry.registerMode(haCanvasMode)
        OrchestratorModeRegistry.registerMode(pluginAuditMode)

        expect(OrchestratorModeRegistry.getMode(OrchestratorExecutorMode.DEFAULT_PROGRAMMER_MODE_ID)).toBeNotNull()
        expect(OrchestratorModeRegistry.modesForTarget("ide").map { it.id }.contains("security_audit")).toBe(true)
        expect(OrchestratorModeRegistry.modesForTarget("hacanvas").map { it.id }.contains("hacanvas")).toBe(true)

        val testLock = KNodePlatformLock()
        val executedLog = mutableListOf<String>()
        val registry = ContextualToolRegistry<Unit>().apply {
            registerTool(
                Tool(
                    name = "read_code",
                    description = "Read code",
                    jsonSchema = OpenAiToolFunctionParameters(
                        properties = mapOf("path" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string"))))
                    ).toBinaryValue(),
                    executor = { args, _ ->
                        testLock.withLock {
                            executedLog.add("read_code:${args["path"]?.asString()}")
                        }
                        "code-ok"
                    }
                ),
                rule = ToolContextRule(category = AiToolCategory.CODE)
            )
            registerTool(
                Tool(
                    name = "draw_rect",
                    description = "Draw rectangle on canvas",
                    jsonSchema = OpenAiToolFunctionParameters().toBinaryValue(),
                    executor = { _, _ ->
                        testLock.withLock {
                            executedLog.add("draw_rect")
                        }
                        "rect-ok"
                    }
                ),
                rule = ToolContextRule(category = AiToolCategory.CANVAS)
            )
        }

        val profile = OrchestratorProfile(
            id = "multi-mode-prof",
            name = "Multi-Mode Profile",
            description = "Profile with programmer and hacanvas executors",
            planner = OrchestratorPlannerConfig(
                providerType = "openai",
                modelId = "gpt-5.4",
                supportedThinkingLevels = listOf(OrchestratorThinkingLevel.LOW, OrchestratorThinkingLevel.HIGH)
            ),
            executorPool = listOf(
                OrchestratorExecutorSlot(
                    executorId = "prog_only",
                    displayName = "Programmer Only",
                    providerType = "openai",
                    modelId = "gpt-5.4-mini",
                    routingDescription = "Code tasks only",
                    complexityTier = OrchestratorComplexityTier.STANDARD,
                    costTier = OrchestratorCostTier.LOW,
                    supportedThinkingLevels = listOf(OrchestratorThinkingLevel.LOW, OrchestratorThinkingLevel.MEDIUM),
                    supportedModes = setOf(OrchestratorExecutorMode.DEFAULT_PROGRAMMER_MODE_ID, "security_audit"),
                    capabilities = OrchestratorExecutorCapabilities(
                        excludedPathPatterns = listOf("secrets/**")
                    )
                ),
                OrchestratorExecutorSlot(
                    executorId = "canvas_exec",
                    displayName = "Canvas Specialist",
                    providerType = "claude",
                    modelId = "claude-sonnet-5",
                    routingDescription = "HA Canvas drawing specialist",
                    complexityTier = OrchestratorComplexityTier.COMPLEX,
                    costTier = OrchestratorCostTier.MEDIUM,
                    supportedThinkingLevels = listOf(OrchestratorThinkingLevel.LOW, OrchestratorThinkingLevel.HIGH),
                    supportedModes = setOf(OrchestratorExecutorMode.HACANVAS_MODE_ID)
                ),
                OrchestratorExecutorSlot(
                    executorId = "disabled_exec",
                    displayName = "Offline",
                    providerType = "lmstudio",
                    modelId = "offline",
                    routingDescription = "Disabled",
                    complexityTier = OrchestratorComplexityTier.TRIVIAL,
                    costTier = OrchestratorCostTier.LOCAL_FREE,
                    enabled = false,
                    fallbackExecutorId = "prog_only"
                )
            ),
            policy = OrchestratorPolicy(
                requireUserApprovalBeforeExecute = true,
                allowParallelExecutorFanOut = true
            )
        )

        // Schema & JSON / BinaryValue round-trip check
        OrchestratorProfileSchema.registerBuiltins()
        expect(SchemaRegistry.getById(OrchestratorProfileSchema.SCHEMA_ID)).toBeNotNull()
        val profileJson = profile.toJson()
        val decodedProfile = OrchestratorProfile.fromJson(profileJson)
        expect(decodedProfile.id).toBe(profile.id)
        expect(decodedProfile.executorPool.size).toBe(3)
        expect(decodedProfile.executorPool[1].supportedModes).toEqual(setOf("hacanvas"))
        expect(decodedProfile.executorPool[0].capabilities.excludedPathPatterns).toEqual(listOf("secrets/**"))
        val binRoundTrip = OrchestratorProfile.fromBinaryValue(profile.toBinaryValue())
        expect(binRoundTrip.policy.requireUserApprovalBeforeExecute).toBe(true)

        val subTaskUpdates = mutableListOf<String>()
        val selectedModes = mutableListOf<String>()
        val listener = object : OrchestratorSessionListener {
            override fun onExecutorSelected(
                executorId: String,
                displayName: String,
                thinkingLevel: OrchestratorThinkingLevel,
                reason: String,
                executorMode: String
            ) {
                testLock.withLock {
                    selectedModes.add("$executorId:$executorMode:${thinkingLevel.wireValue}")
                }
            }

            override fun onSubTaskUpdate(subTaskId: String, title: String, status: String, detail: String?) {
                testLock.withLock {
                    subTaskUpdates.add("$subTaskId:$status")
                }
            }
        }

        // Test:
        // 1) Planner tries routing hacanvas to prog_only -> rejected by mode validation!
        // 2) Planner tries routing excluded path secrets/key.txt to prog_only -> rejected!
        // 3) Planner proposes parallel subTasks: sub1 (programmer on prog_only) + sub2 (hacanvas on canvas_exec),
        //    approval callback rejects once, then approves with overriddenThinkingLevel=HIGH (clamped to MEDIUM on prog_only)!
        var plannerTurn = 0
        var approvalCount = 0
        val resolver = ScriptedOrchestratorResolver { rec, _, emit ->
            when {
                rec.slot is OrchestratorPlannerConfig -> {
                    plannerTurn++
                    when (plannerTurn) {
                        1 -> {
                            // Invalid mode for prog_only
                            emit(
                                toolCallDelta(
                                    id = "bad_mode",
                                    name = "exit_plan_mode",
                                    argsJson = """{"plan":"Draw card","executorId":"prog_only","executorThinkingLevel":"low","routingReason":"test","permissionProfile":"EDIT","executorMode":"hacanvas"}"""
                                )
                            )
                            emit(AiStreamEvent.Done)
                        }
                        2 -> {
                            val errMsg = rec.payload.messages.last { it.role == "tool" }.content.orEmpty()
                            expect(errMsg).toContain("does not support executorMode 'hacanvas'")
                            // Excluded path violation
                            emit(
                                toolCallDelta(
                                    id = "bad_path",
                                    name = "exit_plan_mode",
                                    argsJson = """{"plan":"Read secrets/key.txt","executorId":"prog_only","executorThinkingLevel":"low","routingReason":"test","permissionProfile":"EDIT","executorMode":"programmer"}"""
                                )
                            )
                            emit(AiStreamEvent.Done)
                        }
                        3 -> {
                            val errMsg = rec.payload.messages.last { it.role == "tool" }.content.orEmpty()
                            expect(errMsg).toContain("excluded path")
                            // Valid parallel fan-out proposal (will be rejected once by user approval)
                            emit(
                                toolCallDelta(
                                    id = "fan_try1",
                                    name = "exit_plan_mode",
                                    argsJson = """{
                                      "plan":"Build UI and backend",
                                      "executorId":"prog_only",
                                      "executorThinkingLevel":"high",
                                      "routingReason":"Split code and canvas",
                                      "permissionProfile":"EDIT",
                                      "executorMode":"programmer",
                                      "subTasks":[
                                        {"id":"sub_code","title":"Code","plan":"Read src/main.kt","executorId":"prog_only","executorThinkingLevel":"low","permissionProfile":"EDIT","executorMode":"programmer"},
                                        {"id":"sub_canvas","title":"Canvas","plan":"Draw widget","executorId":"canvas_exec","executorThinkingLevel":"high","permissionProfile":"EDIT","executorMode":"hacanvas"}
                                      ]
                                    }"""
                                )
                            )
                            emit(AiStreamEvent.Done)
                        }
                        4 -> {
                            val rejMsg = rec.payload.messages.last { it.role == "tool" }.content.orEmpty()
                            expect(rejMsg).toContain("Please use security_audit too")
                            emit(
                                toolCallDelta(
                                    id = "fan_try2",
                                    name = "exit_plan_mode",
                                    argsJson = """{
                                      "plan":"Build UI and backend",
                                      "executorId":"prog_only",
                                      "executorThinkingLevel":"low",
                                      "routingReason":"Approved fan-out",
                                      "permissionProfile":"EDIT",
                                      "executorMode":"programmer",
                                      "subTasks":[
                                        {"id":"sub_code","title":"Code","plan":"Read src/main.kt","executorId":"prog_only","executorThinkingLevel":"low","permissionProfile":"EDIT","executorMode":"security_audit"},
                                        {"id":"sub_canvas","title":"Canvas","plan":"Draw widget","executorId":"canvas_exec","executorThinkingLevel":"high","permissionProfile":"EDIT","executorMode":"hacanvas"}
                                      ]
                                    }"""
                                )
                            )
                            emit(AiStreamEvent.Done)
                        }
                        else -> {
                            // PLAN_REVIEW synthesis after parallel subTasks finish
                            val reviewUser = rec.payload.messages.last { it.role == "user" }.content.orEmpty()
                            expect(reviewUser).toContain("sub_code")
                            expect(reviewUser).toContain("sub_canvas")
                            emit(AiStreamEvent.Delta(content = "Synthesized code + hacanvas!"))
                            emit(AiStreamEvent.Done)
                        }
                    }
                }
                rec.slot.modelId == "gpt-5.4-mini" -> {
                    expect(rec.systemPrompt).toContain("AUDIT_MODE_ACTIVE")
                    val toolNames = rec.toolsSchema.map { it.function.name }
                    expect(toolNames.contains("read_code")).toBe(true)
                    expect(toolNames.contains("draw_rect")).toBe(false)
                    if (rec.payload.messages.none { it.role == "tool" }) {
                        emit(toolCallDelta(id = "sub1_tc", name = "read_code", argsJson = """{"path":"src/main.kt"}"""))
                        emit(AiStreamEvent.Done)
                    } else {
                        emit(AiStreamEvent.Delta(content = "Code audited"))
                        emit(AiStreamEvent.Done)
                    }
                }
                else -> {
                    expect(rec.systemPrompt).toContain("HACANVAS_MODE_ACTIVE")
                    val toolNames = rec.toolsSchema.map { it.function.name }
                    expect(toolNames.contains("draw_rect")).toBe(true)
                    expect(toolNames.contains("read_code")).toBe(false)
                    if (rec.payload.messages.none { it.role == "tool" }) {
                        emit(toolCallDelta(id = "sub2_tc", name = "draw_rect", argsJson = "{}"))
                        emit(AiStreamEvent.Done)
                    } else {
                        emit(AiStreamEvent.Delta(content = "Canvas drawn"))
                        emit(AiStreamEvent.Done)
                    }
                }
            }
        }

        val engine = OrchestratorSessionEngine(
            profile = profile,
            state = Unit,
            toolRegistry = registry,
            clientResolver = resolver,
            listener = listener,
            onRequestApproval = { _ ->
                approvalCount++
                if (approvalCount == 1) {
                    OrchestratorPlanApproval(approved = false, feedback = "Please use security_audit too")
                } else {
                    // Override primary thinking level to MAX -> clamped to MEDIUM on prog_only
                    OrchestratorPlanApproval(approved = true, overriddenThinkingLevel = OrchestratorThinkingLevel.MAX)
                }
            }
        )

        val result: OrchestratorRunResult = engine.run("Audit code and draw HA canvas widget")
        expect(result.errorMessage).toBeNull()
        expect(result.phase).toBe(OrchestratorPhase.COMPLETED)
        expect(result.finalResponse).toBe("Synthesized code + hacanvas!")
        expect(selectedModes).toEqual(listOf("prog_only:programmer:medium"))
        expect(executedLog.contains("read_code:src/main.kt")).toBe(true)
        expect(executedLog.contains("draw_rect")).toBe(true)
        expect(subTaskUpdates.contains("sub_code:COMPLETED")).toBe(true)
        expect(subTaskUpdates.contains("sub_canvas:COMPLETED")).toBe(true)

        // Cancellation test
        val abortCtrl = KNodeAbortController()
        val slowResolver = ScriptedOrchestratorResolver { _, _, emit ->
            delay(50)
            abortCtrl.abort()
            emit(AiStreamEvent.Done)
        }
        val cancelEngine = OrchestratorSessionEngine(profile, Unit, registry, slowResolver)
        val cancelRes = cancelEngine.run("Cancel me", signal = abortCtrl.signal)
        expect(cancelRes.phase).toBe(OrchestratorPhase.CANCELLED)
    }

    it("injects post-edit lint feedback on mutating tools and escalates dirty completion to PLAN_REVIEW when requireCleanLintBeforeComplete is enabled", timeoutMs = 15_000L) {
        var workspaceClean = false
        val registry = ContextualToolRegistry<Unit>().apply {
            registerTool(
                Tool(
                    name = "write_code",
                    description = "Write source file",
                    jsonSchema = OpenAiToolFunctionParameters(
                        properties = mapOf(
                            "path" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string"))),
                            "fix" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("boolean")))
                        )
                    ).toBinaryValue(),
                    executor = { args, _ ->
                        if (args["fix"]?.asBoolean() == true) {
                            workspaceClean = true
                        }
                        "wrote:${args["path"]?.asString()}"
                    }
                ),
                rule = ToolContextRule(category = AiToolCategory.FILE)
            )
        }

        val lintHook = object : OrchestratorPostEditLintHook {
            override suspend fun onPostMutatingTool(
                toolName: String,
                args: BinaryValue,
                touchedPaths: List<String>
            ): OrchestratorPostEditLintResult {
                return if (workspaceClean) {
                    OrchestratorPostEditLintResult(clean = true, summary = "0 diagnostics")
                } else {
                    OrchestratorPostEditLintResult(
                        clean = false,
                        summary = "1 error in ${touchedPaths.firstOrNull().orEmpty()}",
                        diagnostics = listOf(
                            OrchestratorLintDiagnostic(
                                filePath = touchedPaths.firstOrNull() ?: "Main.kt",
                                line = 12,
                                column = 5,
                                severity = "error",
                                message = "Unresolved reference foo",
                                code = "UNRESOLVED_REFERENCE"
                            )
                        )
                    )
                }
            }

            override suspend fun checkWorkspaceClean(): OrchestratorPostEditLintResult =
                if (workspaceClean) {
                    OrchestratorPostEditLintResult(clean = true, summary = "Clean")
                } else {
                    OrchestratorPostEditLintResult(
                        clean = false,
                        summary = "Unresolved lint error remains",
                        diagnostics = listOf(
                            OrchestratorLintDiagnostic("Main.kt", 12, 5, "error", "Unresolved reference foo", "UNRESOLVED_REFERENCE")
                        )
                    )
                }
        }

        val profile = OrchestratorProfile(
            planner = OrchestratorPlannerConfig("openai", modelId = "gpt-5.4"),
            executorPool = listOf(
                OrchestratorExecutorSlot(
                    executorId = "exec_coder",
                    displayName = "Coder",
                    providerType = "openai",
                    modelId = "gpt-5.4-mini",
                    routingDescription = "Edits code",
                    complexityTier = OrchestratorComplexityTier.STANDARD,
                    costTier = OrchestratorCostTier.LOW
                )
            ),
            policy = OrchestratorPolicy(requireCleanLintBeforeComplete = true)
        )
        val roundTripped = OrchestratorProfile.fromJson(profile.toJson())
        expect(roundTripped.policy.requireCleanLintBeforeComplete).toBe(true)

        var step = 0
        val resolver = ScriptedOrchestratorResolver { rec, _, emit ->
            step++
            when (step) {
                1 -> {
                    emit(toolCallDelta(id = "p1", name = "exit_plan_mode", argsJson = """{"plan":"Write Main.kt","executorId":"exec_coder","executorThinkingLevel":"none","routingReason":"edit","permissionProfile":"EDIT"}"""))
                    emit(AiStreamEvent.Done)
                }
                2 -> {
                    emit(toolCallDelta(id = "e1", name = "write_code", argsJson = """{"path":"Main.kt","fix":false}"""))
                    emit(AiStreamEvent.Done)
                }
                3 -> {
                    // Tool result must include injected lintFeedback!
                    val lastTool = rec.payload.messages.last { it.role == "tool" }.content.orEmpty()
                    expect(lastTool).toContain("lintFeedback")
                    expect(lastTool).toContain("UNRESOLVED_REFERENCE")
                    // Executor tries to complete while workspace is still dirty -> triggers PLAN_REVIEW escalation
                    emit(AiStreamEvent.Delta(content = "I think I am done"))
                    emit(AiStreamEvent.Done)
                }
                4 -> {
                    // Planner receives PLAN_REVIEW with lint diagnostics
                    val reviewPrompt = rec.payload.messages.last { it.role == "user" }.content.orEmpty()
                    expect(reviewPrompt).toContain("Lint-clean completion guard failed")
                    expect(reviewPrompt).toContain("UNRESOLVED_REFERENCE")
                    emit(toolCallDelta(id = "p2", name = "exit_plan_mode", argsJson = """{"plan":"Fix lint error in Main.kt","executorId":"exec_coder","executorThinkingLevel":"none","routingReason":"fix lint","permissionProfile":"EDIT"}"""))
                    emit(AiStreamEvent.Done)
                }
                5 -> {
                    emit(toolCallDelta(id = "e2", name = "write_code", argsJson = """{"path":"Main.kt","fix":true}"""))
                    emit(AiStreamEvent.Done)
                }
                else -> {
                    emit(AiStreamEvent.Delta(content = "Cleanly fixed Main.kt!"))
                    emit(AiStreamEvent.Done)
                }
            }
        }

        val engine = OrchestratorSessionEngine(
            profile = profile,
            state = Unit,
            toolRegistry = registry,
            clientResolver = resolver,
            postEditLintHook = lintHook
        )
        val result = engine.run("Update Main.kt safely")
        expect(result.phase).toBe(OrchestratorPhase.COMPLETED)
        expect(result.finalResponse).toBe("Cleanly fixed Main.kt!")
        expect(result.planHistory.size).toBe(2)
    }
}
