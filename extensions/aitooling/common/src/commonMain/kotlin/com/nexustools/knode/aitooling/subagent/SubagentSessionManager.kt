package com.nexustools.knode.aitooling.subagent

import com.nexustools.knode.aitooling.internal.KNodeModuleAccess
import com.nexustools.knode.aitooling.orchestrator.OrchestratorClientResolver
import com.nexustools.knode.aitooling.orchestrator.OrchestratorComplexityTier
import com.nexustools.knode.aitooling.orchestrator.OrchestratorCostTier
import com.nexustools.knode.aitooling.orchestrator.OrchestratorExecutorCapabilities
import com.nexustools.knode.aitooling.orchestrator.OrchestratorExecutorMode
import com.nexustools.knode.aitooling.orchestrator.OrchestratorExecutorSlot
import com.nexustools.knode.aitooling.orchestrator.OrchestratorModeRegistry
import com.nexustools.knode.aitooling.orchestrator.OrchestratorPostEditLintHook
import com.nexustools.knode.aitooling.orchestrator.OrchestratorPostEditLintResult
import com.nexustools.knode.aitooling.orchestrator.OrchestratorProfile
import com.nexustools.knode.aitooling.orchestrator.OrchestratorThinkingLevel
import com.nexustools.knode.aitooling.parser.extractLiveThinkingAndReply
import com.nexustools.knode.aitooling.parser.parsePartialJson
import com.nexustools.knode.aitooling.providers.AiChatMessage
import com.nexustools.knode.aitooling.providers.AiStreamEvent
import com.nexustools.knode.aitooling.providers.AiToolCallEntry
import com.nexustools.knode.aitooling.providers.AiToolCallFunction
import com.nexustools.knode.aitooling.tools.AiToolCategory
import com.nexustools.knode.aitooling.tools.ContextualToolRegistry
import com.nexustools.knode.aitooling.tools.Tool
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.launch

/**
 * Antigravity-style multi-subagent coordinator session manager supporting bounded concurrency,
 * nesting depth limits, `"inherit"` or pool-slot executor routing, per-subagent
 * [OrchestratorPostEditLintHook] attachment, reactive `IDLE` resume via [AgentMessageBus],
 * cascading [KNodeAbortController] cancellation (`kill` / `killAll`), and transcript recording.
 */
class SubagentSessionManager<TContext>(
    private val profile: OrchestratorProfile,
    private val state: TContext,
    private val toolRegistry: ContextualToolRegistry<TContext>,
    private val clientResolver: OrchestratorClientResolver,
    private val registry: SubagentRegistry = SubagentRegistry,
    val messageBus: AgentMessageBus = AgentMessageBus(),
    private val postEditLintHookFactory: ((SubagentInstance) -> OrchestratorPostEditLintHook?)? = null,
    private val defaultPostEditLintHook: OrchestratorPostEditLintHook? = null,
    val maxConcurrentSubagents: Int = 4,
    val maxSubagentDepth: Int = 3,
    val rootConversationId: String = "coordinator",
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.Default),
    private val readOnlyToolPredicate: ((String, ContextualToolRegistry<TContext>) -> Boolean)? = null
) {
    private class StreamingToolCallEntry(
        val index: Int,
        var id: String,
        var name: String = "",
        val argumentsBuilder: StringBuilder = StringBuilder()
    )

    private val lock = KNodePlatformLock()
    private val instances = LinkedHashMap<String, SubagentInstance>()
    private val jobs = LinkedHashMap<String, Job>()
    private val settledWaiters = LinkedHashMap<String, MutableList<CompletableDeferred<SubagentInstance>>>()
    private var conversationSeq: Long = 0L
    private var toolSeq: Int = 0

    fun invokeSubagent(
        typeName: String,
        task: String,
        parentConversationId: String = rootConversationId,
        executorId: String = EXECUTOR_INHERIT,
        thinkingLevel: OrchestratorThinkingLevel? = null,
        executorMode: String = OrchestratorExecutorMode.DEFAULT_PROGRAMMER_MODE_ID,
        workspaceMode: SubagentWorkspaceMode = SubagentWorkspaceMode.INHERIT,
        role: String? = null,
        keepAlive: Boolean = true,
        parentSignal: KNodeAbortSignal? = null
    ): SubagentInstance {
        val cleanType = typeName.trim().lowercase()
        val definition = registry.get(cleanType)
            ?: throw KNodeException(
                message = "Unknown subagent type '$typeName'.",
                code = "ERR_UNKNOWN_SUBAGENT_TYPE"
            )
        val cleanTask = task.trim()
        if (cleanTask.isEmpty()) {
            throw KNodeException(
                message = "Subagent task must not be blank.",
                code = "ERR_EMPTY_SUBAGENT_TASK"
            )
        }

        val cleanParentId = parentConversationId.trim().ifEmpty { rootConversationId }
        val parentInstance = lock.withLock { instances[cleanParentId] }
        if (parentInstance != null) {
            val parentDef = registry.get(parentInstance.typeName)
            if (parentDef != null && !parentDef.allowNestedSubagents) {
                throw KNodeException(
                    message = "Subagent '${parentInstance.conversationId}' (type '${parentInstance.typeName}') is not allowed to spawn nested subagents.",
                    code = "ERR_NESTED_SUBAGENT_FORBIDDEN"
                )
            }
        }

        val depth = (parentInstance?.depth ?: 0) + 1
        if (depth > maxSubagentDepth) {
            throw KNodeException(
                message = "Subagent depth $depth exceeds maxSubagentDepth ($maxSubagentDepth).",
                code = "ERR_SUBAGENT_DEPTH_EXCEEDED"
            )
        }

        val cleanModeId = executorMode.trim().ifEmpty { OrchestratorExecutorMode.DEFAULT_PROGRAMMER_MODE_ID }
        val mode = OrchestratorModeRegistry.getMode(cleanModeId)
            ?: throw KNodeException(
                message = "Unknown executor mode '$cleanModeId'.",
                code = "ERR_INVALID_ORCHESTRATOR_MODE"
            )

        val slot = resolveExecutorSlot(executorId, parentInstance)
        if (!slot.supportsMode(mode.id)) {
            throw KNodeException(
                message = "Executor '${slot.executorId}' does not support mode '${mode.id}'.",
                code = "ERR_INVALID_ORCHESTRATOR_MODE"
            )
        }

        val resolvedThinking = clampThinkingLevel(
            requested = thinkingLevel ?: parentInstance?.thinkingLevel ?: OrchestratorThinkingLevel.LOW,
            supported = slot.supportedThinkingLevels
        )

        val abortController = KNodeAbortController()
        val effectiveParentSignal = parentInstance?.abortController?.signal ?: parentSignal
        effectiveParentSignal?.let { sig ->
            if (sig.aborted) {
                abortController.abort(sig.reason)
            } else {
                sig.addAbortListener { reason ->
                    abortController.abort(reason)
                }
            }
        }

        val instance = lock.withLock {
            val activeCount = instances.values.count { it.state in LIVE_STATES }
            if (activeCount >= maxConcurrentSubagents) {
                throw KNodeException(
                    message = "Active subagent count ($activeCount) reached maxConcurrentSubagents ($maxConcurrentSubagents).",
                    code = "ERR_SUBAGENT_CONCURRENCY_LIMIT"
                )
            }
            conversationSeq++
            val convId = "subagent_${cleanType}_$conversationSeq"
            val inst = SubagentInstance(
                conversationId = convId,
                parentConversationId = cleanParentId,
                typeName = definition.typeName,
                role = role?.trim()?.takeIf { it.isNotEmpty() } ?: definition.typeName,
                initialState = if (abortController.signal.aborted) SubagentState.KILLED else SubagentState.RUNNING,
                executorId = slot.executorId,
                thinkingLevel = resolvedThinking,
                executorMode = mode.id,
                workspaceMode = workspaceMode,
                abortController = abortController,
                depth = depth
            )
            inst.appendTranscript(
                SubagentTranscriptEntry(
                    timestampMs = KNodeModuleAccess.nowMillis(),
                    role = "user",
                    content = cleanTask
                )
            )
            instances[convId] = inst
            inst
        }

        if (abortController.signal.aborted) {
            notifySettled(instance)
            return instance
        }

        val lintHook = postEditLintHookFactory?.invoke(instance) ?: defaultPostEditLintHook
        val job = scope.launch {
            runSubagentLoop(
                instance = instance,
                definition = definition,
                slot = slot,
                mode = mode,
                initialTask = cleanTask,
                keepAlive = keepAlive,
                lintHook = lintHook
            )
        }
        lock.withLock {
            jobs[instance.conversationId] = job
        }
        abortController.signal.addAbortListener {
            kill(instance.conversationId)
        }
        return instance
    }

    fun sendMessage(
        recipientId: String,
        content: String,
        senderId: String = rootConversationId,
        kind: AgentMessageKind = AgentMessageKind.MESSAGE
    ): AgentMessage {
        val cleanRecipient = recipientId.trim()
        val inst = lock.withLock { instances[cleanRecipient] }
        if (inst != null && inst.state in TERMINAL_STATES) {
            throw KNodeException(
                message = "Cannot send message to terminated subagent '$cleanRecipient' (state=${inst.state}).",
                code = "ERR_SUBAGENT_TERMINATED"
            )
        }
        if (inst != null && inst.state == SubagentState.IDLE) {
            inst.updateState(SubagentState.RUNNING)
        }
        return messageBus.send(
            senderId = senderId,
            recipientId = cleanRecipient,
            content = content,
            kind = kind
        )
    }

    fun kill(conversationId: String): Boolean {
        val cleanId = conversationId.trim()
        val (inst, job, childIds) = lock.withLock {
            val target = instances[cleanId] ?: return@withLock Triple(null, null, emptyList())
            val j = jobs.remove(cleanId)
            val children = instances.values
                .filter { it.parentConversationId == cleanId && it.state !in TERMINAL_STATES }
                .map { it.conversationId }
            Triple(target, j, children)
        }
        if (inst == null) return false

        val alreadyTerminal = inst.state in TERMINAL_STATES
        if (!alreadyTerminal) {
            inst.updateState(SubagentState.KILLED)
            inst.abortController.abort()
            job?.cancel()
            messageBus.closeRecipient(cleanId)
            notifySettled(inst)
        }
        for (childId in childIds) {
            kill(childId)
        }
        return !alreadyTerminal
    }

    fun killAll(): Int {
        val activeIds = lock.withLock {
            instances.values
                .filter { it.state !in TERMINAL_STATES }
                .map { it.conversationId }
        }
        var killedCount = 0
        for (id in activeIds) {
            if (kill(id)) {
                killedCount++
            }
        }
        return killedCount
    }

    fun listInstances(): List<SubagentInstance> = lock.withLock {
        instances.values.toList()
    }

    fun getInstance(conversationId: String): SubagentInstance? = lock.withLock {
        instances[conversationId.trim()]
    }

    suspend fun awaitSettled(conversationId: String): SubagentInstance {
        val cleanId = conversationId.trim()
        val deferred = lock.withLock {
            val inst = instances[cleanId]
                ?: throw KNodeException(
                    message = "Unknown subagent conversationId '$cleanId'.",
                    code = "ERR_UNKNOWN_SUBAGENT"
                )
            if (inst.state in SETTLED_STATES) {
                return inst
            }
            val d = CompletableDeferred<SubagentInstance>()
            settledWaiters.getOrPut(cleanId) { mutableListOf() }.add(d)
            d
        }
        return deferred.await()
    }

    private suspend fun runSubagentLoop(
        instance: SubagentInstance,
        definition: SubagentDefinition,
        slot: OrchestratorExecutorSlot,
        mode: OrchestratorExecutorMode,
        initialTask: String,
        keepAlive: Boolean,
        lintHook: OrchestratorPostEditLintHook?
    ) {
        val messages = mutableListOf(
            AiChatMessage(role = "user", content = initialTask)
        )
        val allowedTools = computeAllowedTools(definition, mode)
        val allowedToolNames = allowedTools.map { it.name }.toSet()
        val toolSchemas = if (slot.capabilities.supportsToolCalling) {
            allowedTools.map { it.toOpenAiSchema() }
        } else {
            emptyList()
        }
        val systemPrompt = buildSubagentSystemPrompt(instance, definition, slot, mode)

        try {
            while (!instance.abortController.signal.aborted) {
                instance.updateState(SubagentState.RUNNING)
                val outcome = executeConversationTurn(
                    instance = instance,
                    definition = definition,
                    slot = slot,
                    systemPrompt = systemPrompt,
                    toolSchemas = toolSchemas,
                    allowedToolNames = allowedToolNames,
                    messages = messages,
                    lintHook = lintHook
                )

                when (outcome) {
                    is TurnOutcome.Cancelled -> {
                        instance.updateState(SubagentState.KILLED)
                        notifySettled(instance)
                        return
                    }
                    is TurnOutcome.Failed -> {
                        instance.updateState(SubagentState.FAILED, outcome.error)
                        messageBus.send(
                            senderId = instance.conversationId,
                            recipientId = instance.parentConversationId,
                            content = outcome.error,
                            kind = AgentMessageKind.STATUS
                        )
                        notifySettled(instance)
                        return
                    }
                    is TurnOutcome.Blocked -> {
                        instance.updateState(SubagentState.BLOCKED, outcome.reason)
                        messageBus.send(
                            senderId = instance.conversationId,
                            recipientId = instance.parentConversationId,
                            content = outcome.reason,
                            kind = AgentMessageKind.STATUS
                        )
                        notifySettled(instance)
                        if (!keepAlive) return
                    }
                    is TurnOutcome.Completed -> {
                        messageBus.send(
                            senderId = instance.conversationId,
                            recipientId = instance.parentConversationId,
                            content = outcome.reply,
                            kind = AgentMessageKind.REPLY
                        )
                        if (!keepAlive) {
                            instance.updateState(SubagentState.COMPLETED)
                            notifySettled(instance)
                            return
                        }
                        instance.updateState(SubagentState.IDLE)
                        notifySettled(instance)
                    }
                }

                val nextMsg = try {
                    messageBus.awaitMessage(instance.conversationId)
                } catch (_: ClosedReceiveChannelException) {
                    return
                }
                if (instance.abortController.signal.aborted || instance.state == SubagentState.KILLED) {
                    return
                }
                instance.updateState(SubagentState.RUNNING)
                instance.appendTranscript(
                    SubagentTranscriptEntry(
                        timestampMs = nextMsg.timestampMs,
                        role = "user",
                        content = nextMsg.content
                    )
                )
                messages.add(AiChatMessage(role = "user", content = nextMsg.content))
            }
        } catch (err: CancellationException) {
            if (instance.state !in TERMINAL_STATES) {
                instance.updateState(SubagentState.KILLED)
            }
            notifySettled(instance)
            throw err
        } catch (err: Throwable) {
            if (err is Error) throw err
            val msg = err.message ?: err.toString()
            instance.updateState(SubagentState.FAILED, msg)
            notifySettled(instance)
        } finally {
            lock.withLock {
                jobs.remove(instance.conversationId)
            }
        }
    }

    private sealed class TurnOutcome {
        data class Completed(val reply: String) : TurnOutcome()
        data class Blocked(val reason: String) : TurnOutcome()
        data class Failed(val error: String) : TurnOutcome()
        data object Cancelled : TurnOutcome()
    }

    private suspend fun executeConversationTurn(
        instance: SubagentInstance,
        definition: SubagentDefinition,
        slot: OrchestratorExecutorSlot,
        systemPrompt: String,
        toolSchemas: List<com.nexustools.knode.aitooling.tools.OpenAiToolSchema>,
        allowedToolNames: Set<String>,
        messages: MutableList<AiChatMessage>,
        lintHook: OrchestratorPostEditLintHook?
    ): TurnOutcome {
        val maxTurns = profile.policy.maxExecutorTurnsBeforePlanReview.coerceAtLeast(1)
        var turns = 0

        while (turns < maxTurns) {
            if (instance.abortController.signal.aborted) {
                return TurnOutcome.Cancelled
            }
            turns++

            val client = clientResolver.resolveClient(
                slot = slot,
                thinkingLevel = instance.thinkingLevel,
                systemPrompt = systemPrompt,
                toolsSchema = toolSchemas
            )

            val textBuf = StringBuilder()
            val reasoningBuf = StringBuilder()
            val toolCallsMap = LinkedHashMap<Int, StreamingToolCallEntry>()
            var streamError: String? = null

            client.streamChatCompletionWithEffort(
                messages = messages.toList(),
                reasoningMode = instance.thinkingLevel.toAiReasoningMode(),
                explicitEffortOverride = instance.thinkingLevel.wireValue,
                signal = instance.abortController.signal,
                onEvent = { event ->
                    when (event) {
                        is AiStreamEvent.Error -> streamError = event.message
                        is AiStreamEvent.Done -> Unit
                        is AiStreamEvent.Delta -> {
                            event.reasoningContent?.takeIf { it.isNotEmpty() }?.let { reasoningBuf.append(it) }
                            event.content?.takeIf { it.isNotEmpty() }?.let { textBuf.append(it) }
                            for (tc in event.toolCalls) {
                                val entry = toolCallsMap.getOrPut(tc.index) {
                                    val seq = lock.withLock { ++toolSeq }
                                    StreamingToolCallEntry(
                                        index = tc.index,
                                        id = tc.id?.takeIf { it.isNotBlank() } ?: "sub_call_${tc.index}_$seq",
                                        name = tc.function?.name.orEmpty()
                                    )
                                }
                                tc.id?.takeIf { it.isNotBlank() }?.let { entry.id = it }
                                tc.function?.name?.takeIf { it.isNotEmpty() }?.let { fnName ->
                                    if (entry.name.isEmpty()) entry.name = fnName
                                    else if (entry.name != fnName) entry.name += fnName
                                }
                                tc.function?.arguments?.takeIf { it.isNotEmpty() }?.let {
                                    entry.argumentsBuilder.append(it)
                                }
                            }
                        }
                    }
                }
            )

            if (instance.abortController.signal.aborted) {
                return TurnOutcome.Cancelled
            }
            if (streamError != null) {
                return TurnOutcome.Failed(streamError!!)
            }

            if (toolCallsMap.isEmpty()) {
                if (profile.policy.requireCleanLintBeforeComplete && lintHook != null && !definition.readOnly) {
                    val lintCheck = lintHook.checkWorkspaceClean()
                    if (!lintCheck.clean) {
                        val reason = "Subagent '${instance.conversationId}' lint-clean gate failed: ${
                            lintCheck.summary.ifBlank { "${lintCheck.diagnostics.size} diagnostic(s)" }
                        }"
                        instance.appendTranscript(
                            SubagentTranscriptEntry(
                                timestampMs = KNodeModuleAccess.nowMillis(),
                                role = "system",
                                content = reason
                            )
                        )
                        return TurnOutcome.Blocked(reason)
                    }
                }
                val reply = extractLiveThinkingAndReply(textBuf.toString(), reasoningBuf.toString())
                    .visibleReplyText
                    .ifBlank { textBuf.toString().trim() }
                messages.add(AiChatMessage(role = "assistant", content = reply))
                instance.appendTranscript(
                    SubagentTranscriptEntry(
                        timestampMs = KNodeModuleAccess.nowMillis(),
                        role = "assistant",
                        content = reply
                    )
                )
                return TurnOutcome.Completed(reply)
            }

            val orderedCalls = toolCallsMap.values
                .sortedBy { it.index }
                .map { entry ->
                    val seq = lock.withLock { ++toolSeq }
                    AiToolCallEntry(
                        id = entry.id.ifBlank { "sub_call_${entry.name}_$seq" },
                        type = "function",
                        function = AiToolCallFunction(
                            name = entry.name,
                            arguments = entry.argumentsBuilder.toString().ifBlank { "{}" }
                        )
                    )
                }

            messages.add(
                AiChatMessage(
                    role = "assistant",
                    content = textBuf.toString().takeIf { it.isNotEmpty() },
                    toolCalls = orderedCalls
                )
            )

            for (tc in orderedCalls) {
                val toolName = tc.function.name
                val parsedArgs = parsePartialJson(tc.function.arguments)
                val resolvedToolName = when {
                    toolName in allowedToolNames -> toolName
                    "@$toolName" in allowedToolNames -> "@$toolName"
                    else -> null
                }

                val toolPayload = if (resolvedToolName == null) {
                    BinaryObjectCodec.valueToJson(
                        BinaryValue.ofObject(
                            mapOf(
                                "ok" to BinaryValue.ofBoolean(false),
                                "error" to BinaryValue.ofString("Tool '$toolName' is not permitted for subagent '${instance.typeName}'.")
                            )
                        )
                    )
                } else {
                    try {
                        val res = toolRegistry.executeTool(resolvedToolName, state, parsedArgs)
                        var resultJson = when (res) {
                            null -> "null"
                            is BinaryValue -> BinaryObjectCodec.valueToJson(res)
                            is String -> BinaryObjectCodec.encodeToJson(res)
                            else -> BinaryObjectCodec.encodeToJson(res)
                        }
                        if (lintHook != null && !definition.readOnly && !isReadOnlyTool(resolvedToolName)) {
                            val touchedPaths = extractPathsFromArgs(parsedArgs)
                            val lintResult = lintHook.onPostMutatingTool(resolvedToolName, parsedArgs, touchedPaths)
                            if (!lintResult.clean || lintResult.diagnostics.isNotEmpty() || lintResult.summary.isNotBlank()) {
                                resultJson = appendLintFeedback(resultJson, lintResult)
                            }
                        }
                        resultJson
                    } catch (err: Throwable) {
                        if (err is CancellationException || err is Error) throw err
                        BinaryObjectCodec.valueToJson(
                            BinaryValue.ofObject(
                                mapOf(
                                    "ok" to BinaryValue.ofBoolean(false),
                                    "error" to BinaryValue.ofString(err.message ?: err.toString())
                                )
                            )
                        )
                    }
                }

                instance.appendTranscript(
                    SubagentTranscriptEntry(
                        timestampMs = KNodeModuleAccess.nowMillis(),
                        role = "tool",
                        content = toolPayload,
                        toolName = toolName
                    )
                )
                messages.add(
                    AiChatMessage(
                        role = "tool",
                        toolCallId = tc.id,
                        name = toolName,
                        content = toolPayload
                    )
                )
            }
        }

        return TurnOutcome.Blocked("Subagent '${instance.conversationId}' reached max turns ($maxTurns).")
    }

    private fun resolveExecutorSlot(
        requestedExecutorId: String,
        parentInstance: SubagentInstance?
    ): OrchestratorExecutorSlot {
        val clean = requestedExecutorId.trim()
        if (clean.isEmpty() || clean.equals(EXECUTOR_INHERIT, ignoreCase = true)) {
            if (parentInstance != null) {
                profile.executorPool.firstOrNull { it.executorId == parentInstance.executorId && it.enabled }?.let {
                    return it
                }
            }
            profile.executorPool.firstOrNull { it.enabled }?.let { return it }
            return OrchestratorExecutorSlot(
                executorId = EXECUTOR_INHERIT,
                displayName = "Inherited Planner Executor",
                providerType = profile.planner.providerType,
                providerConfigId = profile.planner.providerConfigId,
                modelId = profile.planner.modelId,
                customBaseUrl = profile.planner.customBaseUrl,
                routingDescription = "Inherited from coordinator planner",
                complexityTier = OrchestratorComplexityTier.STANDARD,
                costTier = OrchestratorCostTier.MEDIUM,
                supportedThinkingLevels = profile.planner.supportedThinkingLevels,
                capabilities = OrchestratorExecutorCapabilities(),
                enabled = true
            )
        }

        return profile.executorPool.firstOrNull { it.executorId == clean && it.enabled }
            ?: throw KNodeException(
                message = "Executor '$clean' is not registered or enabled in executorPool.",
                code = "ERR_UNKNOWN_EXECUTOR"
            )
    }

    private fun computeAllowedTools(
        definition: SubagentDefinition,
        mode: OrchestratorExecutorMode
    ): List<Tool<TContext>> {
        val active = toolRegistry.getActiveTools(state)
        return active.filter { tool ->
            val rawName = tool.name
            val cleanName = rawName.removePrefix("@")
            if (!definition.allowNestedSubagents && cleanName in COORDINATOR_MANAGEMENT_TOOLS) {
                return@filter false
            }
            if (definition.readOnly && !isReadOnlyTool(rawName)) {
                return@filter false
            }
            val defNameOk = definition.allowedTools.isEmpty() ||
                rawName in definition.allowedTools ||
                cleanName in definition.allowedTools
            val modeNameOk = mode.allowedToolNames.isEmpty() ||
                rawName in mode.allowedToolNames ||
                cleanName in mode.allowedToolNames
            val cat = resolveToolCategory(rawName)
            val modeCatOk = mode.allowedToolCategories.isEmpty() ||
                (cat != null && cat in mode.allowedToolCategories)
            defNameOk && modeNameOk && modeCatOk
        }
    }

    private fun resolveToolCategory(toolName: String): AiToolCategory? =
        toolRegistry.getToolRule(toolName)?.category
            ?: toolRegistry.getAiTool(toolName)?.category
            ?: toolRegistry.getTool(toolName)?.contextRule?.category

    private fun isReadOnlyTool(toolName: String): Boolean {
        if (readOnlyToolPredicate != null) {
            return readOnlyToolPredicate.invoke(toolName, toolRegistry)
        }
        val cat = resolveToolCategory(toolName)
        if (cat == AiToolCategory.INSPECT) return true
        val lower = toolName.removePrefix("@").lowercase()
        return READ_ONLY_PREFIXES.any { lower.startsWith(it) }
    }

    private fun clampThinkingLevel(
        requested: OrchestratorThinkingLevel,
        supported: List<OrchestratorThinkingLevel>
    ): OrchestratorThinkingLevel {
        if (supported.isEmpty()) return OrchestratorThinkingLevel.NONE
        if (requested in supported) return requested
        val sorted = supported.sortedBy { it.rank }
        return sorted.lastOrNull { it.rank <= requested.rank } ?: sorted.first()
    }

    private fun buildSubagentSystemPrompt(
        instance: SubagentInstance,
        definition: SubagentDefinition,
        slot: OrchestratorExecutorSlot,
        mode: OrchestratorExecutorMode
    ): String = buildString {
        append("You are subagent '${instance.conversationId}' (type='${definition.typeName}', role='${instance.role}', ")
        append("executor='${slot.executorId}', mode='${mode.id}', workspaceMode=${instance.workspaceMode.name}).\n")
        if (definition.readOnly) {
            append("You are strictly READ-ONLY and must not attempt to modify files or state.\n")
        }
        if (definition.systemPrompt.isNotBlank()) {
            append("\n")
            append(definition.systemPrompt.trim())
            append("\n")
        }
        if (mode.systemPromptAddon.isNotBlank()) {
            append("\n")
            append(mode.systemPromptAddon.trim())
            append("\n")
        }
    }.trim()

    private fun extractPathsFromArgs(args: BinaryValue): List<String> {
        val pathKeys = setOf("path", "file", "filepath", "targetpath", "dir", "directory", "uri", "source", "destination", "paths", "files")
        val collected = mutableListOf<String>()
        for ((k, v) in args.mapEntries) {
            if (k.lowercase() in pathKeys) {
                if (v.isString) {
                    v.asString()?.takeIf { it.isNotBlank() }?.let { collected.add(it) }
                } else if (v.isArray) {
                    for (el in v.arrayElements) {
                        el.asString()?.takeIf { it.isNotBlank() }?.let { collected.add(it) }
                    }
                }
            }
        }
        return collected.distinct()
    }

    private fun appendLintFeedback(resultJson: String, lintResult: OrchestratorPostEditLintResult): String {
        val diagValues = lintResult.diagnostics.map { d ->
            BinaryValue.ofObject(
                linkedMapOf<String, BinaryValue>(
                    "filePath" to BinaryValue.ofString(d.filePath),
                    "line" to BinaryValue.ofInt(d.line),
                    "column" to BinaryValue.ofInt(d.column),
                    "severity" to BinaryValue.ofString(d.severity),
                    "message" to BinaryValue.ofString(d.message)
                ).apply {
                    d.code?.let { put("code", BinaryValue.ofString(it)) }
                }
            )
        }
        return BinaryObjectCodec.valueToJson(
            BinaryValue.ofObject(
                linkedMapOf(
                    "result" to BinaryValue.ofString(resultJson),
                    "lintFeedback" to BinaryValue.ofObject(
                        linkedMapOf(
                            "clean" to BinaryValue.ofBoolean(lintResult.clean),
                            "summary" to BinaryValue.ofString(lintResult.summary),
                            "diagnostics" to BinaryValue.ofArray(diagValues)
                        )
                    )
                )
            )
        )
    }

    private fun notifySettled(instance: SubagentInstance) {
        val waiters = lock.withLock {
            settledWaiters.remove(instance.conversationId).orEmpty()
        }
        for (waiter in waiters) {
            waiter.complete(instance)
        }
    }

    companion object {
        const val EXECUTOR_INHERIT: String = "inherit"

        private val LIVE_STATES = setOf(
            SubagentState.RUNNING,
            SubagentState.WAITING,
            SubagentState.IDLE,
            SubagentState.BLOCKED
        )
        private val TERMINAL_STATES = setOf(
            SubagentState.COMPLETED,
            SubagentState.FAILED,
            SubagentState.KILLED
        )
        private val SETTLED_STATES = setOf(
            SubagentState.IDLE,
            SubagentState.BLOCKED,
            SubagentState.COMPLETED,
            SubagentState.FAILED,
            SubagentState.KILLED
        )
        private val COORDINATOR_MANAGEMENT_TOOLS = setOf(
            "define_subagent",
            "invoke_subagent",
            "manage_subagents"
        )
        private val READ_ONLY_PREFIXES = listOf(
            "read_", "list_", "get_", "find_", "search_", "grep_", "inspect_", "view_", "stat_", "lookup"
        )
    }
}
