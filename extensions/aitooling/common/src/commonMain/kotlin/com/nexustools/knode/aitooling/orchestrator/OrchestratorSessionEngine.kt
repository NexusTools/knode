package com.nexustools.knode.aitooling.orchestrator

import com.nexustools.knode.aitooling.internal.KNodeModuleAccess
import com.nexustools.knode.aitooling.parser.extractLiveThinkingAndReply
import com.nexustools.knode.aitooling.parser.parsePartialJson
import com.nexustools.knode.aitooling.providers.AbstractAiStreamClient
import com.nexustools.knode.aitooling.providers.AiChatMessage
import com.nexustools.knode.aitooling.providers.AiStreamEvent
import com.nexustools.knode.aitooling.providers.AiToolCallEntry
import com.nexustools.knode.aitooling.providers.AiToolCallFunction
import com.nexustools.knode.aitooling.tools.AiToolCategory
import com.nexustools.knode.aitooling.tools.ContextualToolRegistry
import com.nexustools.knode.aitooling.tools.OpenAiToolFunction
import com.nexustools.knode.aitooling.tools.OpenAiToolFunctionParameters
import com.nexustools.knode.aitooling.tools.OpenAiToolSchema
import com.nexustools.knode.aitooling.tools.Tool
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * Two-tier adaptive-thinking orchestrator engine pairing a Tier-1 Planner (running in
 * read-only Plan Mode with dynamic `set_thinking_level` and `exit_plan_mode` routing)
 * with a pool of Tier-2 Executors supporting specialized [OrchestratorExecutorMode]s,
 * permission profiles, excluded path guards, stall detection, parallel sub-task fan-out,
 * and automatic `PLAN_REVIEW` escalation.
 */
class OrchestratorSessionEngine<TContext>(
    private val profile: OrchestratorProfile,
    private val state: TContext,
    private val toolRegistry: ContextualToolRegistry<TContext>,
    private val clientResolver: OrchestratorClientResolver,
    private val listener: OrchestratorSessionListener? = null,
    private val onRequestApproval: (suspend (OrchestratorPlanDecision) -> OrchestratorPlanApproval)? = null,
    private val readOnlyToolPredicate: ((String, ContextualToolRegistry<TContext>) -> Boolean)? = null,
    private val postEditLintHook: OrchestratorPostEditLintHook? = null
) {
    private class StreamingToolCallEntry(
        val index: Int,
        var id: String,
        var name: String = "",
        val argumentsBuilder: StringBuilder = StringBuilder()
    )

    private data class StreamTurnOutput(
        val text: String,
        val reasoning: String,
        val toolCalls: List<AiToolCallEntry>,
        val errorMessage: String?
    )

    private sealed class ExecuteOutcome {
        data class Completed(val responseText: String, val turnsUsed: Int) : ExecuteOutcome()
        data class ReviewRequested(
            val summary: String,
            val reason: String,
            val needsDecision: Boolean,
            val partialProgress: String?,
            val turnsUsed: Int
        ) : ExecuteOutcome()
        data class Failed(val message: String, val turnsUsed: Int) : ExecuteOutcome()
        data class Cancelled(val turnsUsed: Int) : ExecuteOutcome()
    }

    private data class ValidatedPlanResolution(
        val decision: OrchestratorPlanDecision? = null,
        val primarySlot: OrchestratorExecutorSlot? = null,
        val errorMessage: String? = null
    )

    private val controlLock = KNodePlatformLock()
    private var activeAbortController: KNodeAbortController? = null
    private var toolSeq = 0
    private var currentPhase: OrchestratorPhase = OrchestratorPhase.PLANNING

    fun cancel() {
        controlLock.withLock {
            activeAbortController?.abort()
        }
    }

    suspend fun run(
        prompt: String,
        signal: KNodeAbortSignal? = null
    ): OrchestratorRunResult {
        val cleanedPrompt = prompt.trim()
        if (cleanedPrompt.isEmpty()) {
            throw KNodeException(
                message = "Orchestrator prompt must not be blank",
                code = "ERR_EMPTY_ORCHESTRATOR_PROMPT"
            )
        }

        val internalController = KNodeAbortController()
        controlLock.withLock {
            activeAbortController = internalController
        }
        val effectiveSignal = if (signal != null) {
            KNodeAbortSignal.any(listOf(signal, internalController.signal))
        } else {
            internalController.signal
        }

        val planHistory = mutableListOf<OrchestratorPlanDecision>()
        var executedTurns = 0
        var plannerThinkingChanges = 0
        var plannerTurnsUsed = 0
        var plannerThinkingLevel = profile.planner.defaultStartingThinkingLevel
        val plannerMessages = mutableListOf(
            AiChatMessage(role = "user", content = cleanedPrompt)
        )

        currentPhase = OrchestratorPhase.PLANNING
        listener?.onPhaseChanged(OrchestratorPhase.PLANNING, OrchestratorPhase.PLANNING)

        try {
            while (true) {
                if (effectiveSignal.aborted) {
                    return finishCancelled(
                        planHistory = planHistory,
                        executedTurns = executedTurns,
                        plannerThinkingChanges = plannerThinkingChanges
                    )
                }

                if (plannerTurnsUsed >= profile.policy.maxPlanningTurns) {
                    return finishFailed(
                        message = "Planner exceeded maxPlanningTurns (${profile.policy.maxPlanningTurns}) without completing.",
                        planHistory = planHistory,
                        executedTurns = executedTurns,
                        plannerThinkingChanges = plannerThinkingChanges
                    )
                }
                plannerTurnsUsed++

                val availableSnapshots = probeExecutorAvailability()
                val plannerSystemPrompt = buildPlannerSystemPrompt(
                    currentThinking = plannerThinkingLevel,
                    availabilityMap = availableSnapshots
                )
                val plannerTools = buildPlannerToolSchemas()

                val plannerClient = clientResolver.resolveClient(
                    slot = profile.planner,
                    thinkingLevel = plannerThinkingLevel,
                    systemPrompt = plannerSystemPrompt,
                    toolsSchema = plannerTools
                )

                val turnOut = executeModelTurn(
                    role = "planner",
                    client = plannerClient,
                    messages = plannerMessages,
                    thinkingLevel = plannerThinkingLevel,
                    signal = effectiveSignal
                )

                if (effectiveSignal.aborted) {
                    return finishCancelled(
                        planHistory = planHistory,
                        executedTurns = executedTurns,
                        plannerThinkingChanges = plannerThinkingChanges
                    )
                }

                if (turnOut.errorMessage != null) {
                    return finishFailed(
                        message = turnOut.errorMessage,
                        planHistory = planHistory,
                        executedTurns = executedTurns,
                        plannerThinkingChanges = plannerThinkingChanges
                    )
                }

                if (turnOut.toolCalls.isEmpty()) {
                    val finalReply = extractLiveThinkingAndReply(turnOut.text, turnOut.reasoning)
                        .visibleReplyText
                        .ifBlank { turnOut.text.trim() }
                    transitionPhase(OrchestratorPhase.COMPLETED)
                    val result = OrchestratorRunResult(
                        phase = OrchestratorPhase.COMPLETED,
                        finalResponse = finalReply,
                        planHistory = planHistory.toList(),
                        executedTurns = executedTurns,
                        plannerThinkingChanges = plannerThinkingChanges,
                        totalInputTokens = 0,
                        totalOutputTokens = 0
                    )
                    listener?.onCompleted(result)
                    return result
                }

                plannerMessages.add(
                    AiChatMessage(
                        role = "assistant",
                        content = turnOut.text.takeIf { it.isNotEmpty() },
                        toolCalls = turnOut.toolCalls
                    )
                )

                var handoffToPlanReview = false
                for (tc in turnOut.toolCalls) {
                    val toolName = tc.function.name
                    val parsedArgs = parsePartialJson(tc.function.arguments)

                    when (toolName) {
                        TOOL_SET_THINKING_LEVEL -> {
                            listener?.onToolEvent("planner", tc.id, toolName, "STARTED", args = parsedArgs)
                            val rawLevel = parsedArgs["level"]?.asString()
                            val reason = parsedArgs["reason"]?.asString().orEmpty()
                            val targetLevel = OrchestratorThinkingLevel.fromWireValue(rawLevel)
                            val payload = if (targetLevel == null || targetLevel !in profile.planner.supportedThinkingLevels) {
                                val supported = profile.planner.supportedThinkingLevels.joinToString(", ") { it.wireValue }
                                val err = "Unsupported planner thinking level '${rawLevel.orEmpty()}'. Supported: [$supported]."
                                listener?.onToolEvent("planner", tc.id, toolName, "FAILED", args = parsedArgs, errorMessage = err)
                                errorJson(err)
                            } else {
                                val prevLevel = plannerThinkingLevel
                                if (prevLevel != targetLevel) {
                                    plannerThinkingLevel = targetLevel
                                    plannerThinkingChanges++
                                    listener?.onPlannerThinkingLevelChanged(prevLevel, targetLevel, reason)
                                }
                                val okVal = BinaryValue.ofObject(
                                    linkedMapOf(
                                        "ok" to BinaryValue.ofBoolean(true),
                                        "previousLevel" to BinaryValue.ofString(prevLevel.wireValue),
                                        "thinkingLevel" to BinaryValue.ofString(targetLevel.wireValue),
                                        "reason" to BinaryValue.ofString(reason)
                                    )
                                )
                                listener?.onToolEvent("planner", tc.id, toolName, "COMPLETED", args = parsedArgs, result = okVal)
                                BinaryObjectCodec.valueToJson(okVal)
                            }
                            plannerMessages.add(
                                AiChatMessage(
                                    role = "tool",
                                    toolCallId = tc.id,
                                    name = toolName,
                                    content = payload
                                )
                            )
                        }

                        TOOL_EXIT_PLAN_MODE -> {
                            listener?.onToolEvent("planner", tc.id, toolName, "STARTED", args = parsedArgs)
                            val resolution = resolveAndValidatePlanDecision(parsedArgs, availableSnapshots)
                            if (resolution.errorMessage != null || resolution.decision == null || resolution.primarySlot == null) {
                                val errMsg = resolution.errorMessage ?: "Invalid exit_plan_mode arguments."
                                listener?.onToolEvent("planner", tc.id, toolName, "FAILED", args = parsedArgs, errorMessage = errMsg)
                                plannerMessages.add(
                                    AiChatMessage(
                                        role = "tool",
                                        toolCallId = tc.id,
                                        name = toolName,
                                        content = errorJson(errMsg)
                                    )
                                )
                                continue
                            }

                            var decision = resolution.decision
                            var selectedSlot = resolution.primarySlot
                            listener?.onPlanProposed(decision)

                            if (onRequestApproval != null) {
                                transitionPhase(OrchestratorPhase.AWAITING_APPROVAL)
                                val approval = onRequestApproval.invoke(decision)
                                if (effectiveSignal.aborted) {
                                    return finishCancelled(
                                        planHistory = planHistory,
                                        executedTurns = executedTurns,
                                        plannerThinkingChanges = plannerThinkingChanges
                                    )
                                }
                                if (!approval.approved) {
                                    val feedback = approval.feedback?.takeIf { it.isNotBlank() }
                                        ?: "Plan rejected by user."
                                    transitionPhase(OrchestratorPhase.PLANNING)
                                    val rejVal = BinaryValue.ofObject(
                                        linkedMapOf(
                                            "ok" to BinaryValue.ofBoolean(false),
                                            "approved" to BinaryValue.ofBoolean(false),
                                            "feedback" to BinaryValue.ofString(feedback)
                                        )
                                    )
                                    listener?.onToolEvent("planner", tc.id, toolName, "REJECTED", args = parsedArgs, errorMessage = feedback)
                                    plannerMessages.add(
                                        AiChatMessage(
                                            role = "tool",
                                            toolCallId = tc.id,
                                            name = toolName,
                                            content = BinaryObjectCodec.valueToJson(rejVal)
                                        )
                                    )
                                    continue
                                }
                                val overriddenExecId = approval.overriddenExecutorId?.trim()?.takeIf { it.isNotEmpty() }
                                if (overriddenExecId != null && overriddenExecId != decision.executorId) {
                                    val overrideSlot = profile.executorPool.firstOrNull {
                                        it.executorId == overriddenExecId && it.enabled && (availableSnapshots[it.executorId] == true)
                                    } ?: throw KNodeException(
                                        message = "Approval override executor '$overriddenExecId' is not enabled or available.",
                                        code = "ERR_INVALID_APPROVAL_OVERRIDE"
                                    )
                                    if (!overrideSlot.supportsMode(decision.executorMode)) {
                                        throw KNodeException(
                                            message = "Approval override executor '${overrideSlot.executorId}' does not support mode '${decision.executorMode}'.",
                                            code = "ERR_INVALID_APPROVAL_OVERRIDE"
                                        )
                                    }
                                    selectedSlot = overrideSlot
                                    decision = decision.copy(executorId = overrideSlot.executorId)
                                }
                                val overriddenLevel = approval.overriddenThinkingLevel
                                if (overriddenLevel != null) {
                                    decision = decision.copy(
                                        executorThinkingLevel = clampThinkingLevel(overriddenLevel, selectedSlot.supportedThinkingLevels)
                                    )
                                }
                            } else if (profile.policy.requireUserApprovalBeforeExecute) {
                                return finishFailed(
                                    message = "User approval is required before execution, but no approval callback was provided.",
                                    planHistory = planHistory,
                                    executedTurns = executedTurns,
                                    plannerThinkingChanges = plannerThinkingChanges
                                )
                            }

                            planHistory.add(decision)
                            listener?.onToolEvent("planner", tc.id, toolName, "COMPLETED", args = parsedArgs)
                            transitionPhase(OrchestratorPhase.EXECUTING)
                            listener?.onExecutorSelected(
                                executorId = selectedSlot.executorId,
                                displayName = selectedSlot.displayName,
                                thinkingLevel = decision.executorThinkingLevel,
                                reason = decision.routingReason,
                                executorMode = decision.executorMode
                            )

                            val execOutcome = executePlannedWork(
                                decision = decision,
                                primarySlot = selectedSlot,
                                availabilityMap = availableSnapshots,
                                signal = effectiveSignal
                            )

                            when (execOutcome) {
                                is ExecuteOutcome.Cancelled -> {
                                    executedTurns += execOutcome.turnsUsed
                                    return finishCancelled(
                                        planHistory = planHistory,
                                        executedTurns = executedTurns,
                                        plannerThinkingChanges = plannerThinkingChanges
                                    )
                                }
                                is ExecuteOutcome.Failed -> {
                                    executedTurns += execOutcome.turnsUsed
                                    return finishFailed(
                                        message = execOutcome.message,
                                        planHistory = planHistory,
                                        executedTurns = executedTurns,
                                        plannerThinkingChanges = plannerThinkingChanges
                                    )
                                }
                                is ExecuteOutcome.Completed -> {
                                    executedTurns += execOutcome.turnsUsed
                                    transitionPhase(OrchestratorPhase.COMPLETED)
                                    val result = OrchestratorRunResult(
                                        phase = OrchestratorPhase.COMPLETED,
                                        finalResponse = execOutcome.responseText,
                                        planHistory = planHistory.toList(),
                                        executedTurns = executedTurns,
                                        plannerThinkingChanges = plannerThinkingChanges,
                                        totalInputTokens = 0,
                                        totalOutputTokens = 0
                                    )
                                    listener?.onCompleted(result)
                                    return result
                                }
                                is ExecuteOutcome.ReviewRequested -> {
                                    executedTurns += execOutcome.turnsUsed
                                    val toolAck = BinaryObjectCodec.valueToJson(
                                        BinaryValue.ofObject(
                                            linkedMapOf(
                                                "ok" to BinaryValue.ofBoolean(true),
                                                "status" to BinaryValue.ofString("plan_review_requested"),
                                                "summary" to BinaryValue.ofString(execOutcome.summary),
                                                "reason" to BinaryValue.ofString(execOutcome.reason)
                                            )
                                        )
                                    )
                                    plannerMessages.add(
                                        AiChatMessage(
                                            role = "tool",
                                            toolCallId = tc.id,
                                            name = toolName,
                                            content = toolAck
                                        )
                                    )

                                    val prevLevel = plannerThinkingLevel
                                    val resetLevel = profile.planner.defaultStartingThinkingLevel
                                    if (prevLevel != resetLevel) {
                                        plannerThinkingLevel = resetLevel
                                        plannerThinkingChanges++
                                        listener?.onPlannerThinkingLevelChanged(
                                            prevLevel,
                                            resetLevel,
                                            "Reset to planner default level for Plan Review"
                                        )
                                    }
                                    transitionPhase(OrchestratorPhase.PLAN_REVIEW)

                                    val reviewPrompt = buildString {
                                        append("[PLAN REVIEW REQUESTED]\n")
                                        append("Reason: ${execOutcome.reason}\n")
                                        append("Needs decision: ${execOutcome.needsDecision}\n")
                                        append("Summary: ${execOutcome.summary}\n")
                                        if (!execOutcome.partialProgress.isNullOrBlank()) {
                                            append("Progress / Outputs:\n${execOutcome.partialProgress}\n")
                                        }
                                        append("Review the progress above. Either reply directly with the final answer, or call set_thinking_level / exit_plan_mode to route the next execution phase.")
                                    }
                                    plannerMessages.add(AiChatMessage(role = "user", content = reviewPrompt))
                                    handoffToPlanReview = true
                                }
                            }
                            if (handoffToPlanReview) break
                        }

                        else -> {
                            if (!isAllowedPlannerRegistryTool(toolName)) {
                                val refusedMsg = "Tool '$toolName' is disabled in Plan Mode (read-only). Only read-only discovery tools, set_thinking_level, and exit_plan_mode are permitted."
                                listener?.onToolEvent("planner", tc.id, toolName, "REFUSED", args = parsedArgs, errorMessage = refusedMsg)
                                plannerMessages.add(
                                    AiChatMessage(
                                        role = "tool",
                                        toolCallId = tc.id,
                                        name = toolName,
                                        content = errorJson(refusedMsg)
                                    )
                                )
                            } else {
                                listener?.onToolEvent("planner", tc.id, toolName, "STARTED", args = parsedArgs)
                                val resultPayload = executeRegistryToolSafely(
                                    role = "planner",
                                    toolCallId = tc.id,
                                    toolName = toolName,
                                    args = parsedArgs,
                                    excludedPathPatterns = emptyList()
                                )
                                plannerMessages.add(
                                    AiChatMessage(
                                        role = "tool",
                                        toolCallId = tc.id,
                                        name = toolName,
                                        content = resultPayload
                                    )
                                )
                            }
                        }
                    }
                }
            }
        } catch (err: Throwable) {
            if (err is CancellationException || err is Error) throw err
            return finishFailed(
                message = err.message ?: err.toString(),
                planHistory = planHistory,
                executedTurns = executedTurns,
                plannerThinkingChanges = plannerThinkingChanges
            )
        } finally {
            controlLock.withLock {
                if (activeAbortController === internalController) {
                    activeAbortController = null
                }
            }
        }
    }

    private suspend fun executePlannedWork(
        decision: OrchestratorPlanDecision,
        primarySlot: OrchestratorExecutorSlot,
        availabilityMap: Map<String, Boolean>,
        signal: KNodeAbortSignal
    ): ExecuteOutcome {
        if (decision.subTasks.isNotEmpty() && profile.policy.allowParallelExecutorFanOut) {
            return executeSubTaskFanOut(decision, availabilityMap, signal)
        }
        return executeSingleExecutor(
            role = "executor:${primarySlot.executorId}",
            slot = primarySlot,
            planText = decision.plan,
            thinkingLevel = decision.executorThinkingLevel,
            permissionProfile = decision.permissionProfile,
            modeId = decision.executorMode,
            reviewAfterSteps = decision.reviewAfterSteps,
            signal = signal
        )
    }

    private suspend fun executeSubTaskFanOut(
        decision: OrchestratorPlanDecision,
        availabilityMap: Map<String, Boolean>,
        signal: KNodeAbortSignal
    ): ExecuteOutcome = coroutineScope {
        val jobs = decision.subTasks.map { sub ->
            async {
                val slot = profile.executorPool.firstOrNull {
                    it.executorId == sub.executorId && it.enabled && (availabilityMap[it.executorId] == true)
                } ?: return@async sub to ExecuteOutcome.Failed(
                    message = "Sub-task '${sub.id}' executor '${sub.executorId}' is unavailable.",
                    turnsUsed = 0
                )
                listener?.onSubTaskUpdate(
                    subTaskId = sub.id,
                    title = sub.title,
                    status = "STARTED",
                    detail = "executor=${slot.executorId}, mode=${sub.executorMode}, thinking=${sub.executorThinkingLevel.wireValue}"
                )
                val outcome = executeSingleExecutor(
                    role = "subtask:${sub.id}",
                    slot = slot,
                    planText = sub.plan,
                    thinkingLevel = sub.executorThinkingLevel,
                    permissionProfile = sub.permissionProfile,
                    modeId = sub.executorMode,
                    reviewAfterSteps = decision.reviewAfterSteps,
                    signal = signal
                )
                val statusLabel = when (outcome) {
                    is ExecuteOutcome.Completed -> "COMPLETED"
                    is ExecuteOutcome.ReviewRequested -> "REVIEW_REQUESTED"
                    is ExecuteOutcome.Failed -> "FAILED"
                    is ExecuteOutcome.Cancelled -> "CANCELLED"
                }
                val detail = when (outcome) {
                    is ExecuteOutcome.Completed -> outcome.responseText.take(200)
                    is ExecuteOutcome.ReviewRequested -> outcome.reason
                    is ExecuteOutcome.Failed -> outcome.message
                    is ExecuteOutcome.Cancelled -> "Cancelled"
                }
                listener?.onSubTaskUpdate(sub.id, sub.title, statusLabel, detail)
                sub to outcome
            }
        }

        val results = jobs.awaitAll()
        var totalTurns = 0
        var cancelled = false
        var needsReview = false
        val summaryBuilder = StringBuilder()

        for ((sub, outcome) in results) {
            when (outcome) {
                is ExecuteOutcome.Cancelled -> {
                    totalTurns += outcome.turnsUsed
                    cancelled = true
                }
                is ExecuteOutcome.Failed -> {
                    totalTurns += outcome.turnsUsed
                    needsReview = true
                    summaryBuilder.append("- [${sub.id}] (${sub.title}, mode=${sub.executorMode}) FAILED: ${outcome.message}\n")
                }
                is ExecuteOutcome.ReviewRequested -> {
                    totalTurns += outcome.turnsUsed
                    needsReview = true
                    summaryBuilder.append("- [${sub.id}] (${sub.title}, mode=${sub.executorMode}) REVIEW REQUESTED (${outcome.reason}): ${outcome.summary}\n")
                }
                is ExecuteOutcome.Completed -> {
                    totalTurns += outcome.turnsUsed
                    summaryBuilder.append("- [${sub.id}] (${sub.title}, mode=${sub.executorMode}) COMPLETED:\n${outcome.responseText}\n")
                }
            }
        }

        if (cancelled || signal.aborted) {
            return@coroutineScope ExecuteOutcome.Cancelled(totalTurns)
        }

        ExecuteOutcome.ReviewRequested(
            summary = "Parallel sub-task fan-out finished (${results.size} sub-tasks).",
            reason = if (needsReview) {
                "One or more sub-tasks requested plan review or failed"
            } else {
                "All parallel sub-tasks completed; synthesize final output"
            },
            needsDecision = needsReview,
            partialProgress = summaryBuilder.toString().trim(),
            turnsUsed = totalTurns
        )
    }

    private suspend fun executeSingleExecutor(
        role: String,
        slot: OrchestratorExecutorSlot,
        planText: String,
        thinkingLevel: OrchestratorThinkingLevel,
        permissionProfile: OrchestratorPermissionProfile,
        modeId: String,
        reviewAfterSteps: Int?,
        signal: KNodeAbortSignal
    ): ExecuteOutcome {
        val mode = OrchestratorModeRegistry.getMode(modeId)
            ?: return ExecuteOutcome.Failed(
                message = "Unknown executor mode '$modeId'.",
                turnsUsed = 0
            )
        if (!slot.supportsMode(mode.id)) {
            return ExecuteOutcome.Failed(
                message = "Executor '${slot.executorId}' does not support mode '${mode.id}'.",
                turnsUsed = 0
            )
        }

        val executorTools = buildExecutorToolSchemas(slot, permissionProfile, mode)
        val allowedRegistryToolNames = computeAllowedExecutorRegistryTools(slot, permissionProfile, mode)
            .map { it.name }
            .toSet()
        val systemPrompt = buildExecutorSystemPrompt(slot, permissionProfile, mode, planText)
        val client = clientResolver.resolveClient(
            slot = slot,
            thinkingLevel = thinkingLevel,
            systemPrompt = systemPrompt,
            toolsSchema = executorTools
        )

        val messages = mutableListOf(
            AiChatMessage(
                role = "user",
                content = "Execute the following plan:\n$planText"
            )
        )
        val maxTurns = minOf(
            reviewAfterSteps?.takeIf { it > 0 } ?: Int.MAX_VALUE,
            profile.policy.maxExecutorTurnsBeforePlanReview.coerceAtLeast(1)
        )
        val stallLimit = profile.policy.consecutiveIdenticalToolCallLimit.coerceAtLeast(2)

        var turnsUsed = 0
        var lastToolSignature: String? = null
        var consecutiveIdenticalCount = 0
        val progressTranscript = StringBuilder()

        while (turnsUsed < maxTurns) {
            if (signal.aborted) {
                return ExecuteOutcome.Cancelled(turnsUsed)
            }
            turnsUsed++

            val turnOut = executeModelTurn(
                role = role,
                client = client,
                messages = messages,
                thinkingLevel = thinkingLevel,
                signal = signal
            )
            if (signal.aborted) {
                return ExecuteOutcome.Cancelled(turnsUsed)
            }
            if (turnOut.errorMessage != null) {
                return ExecuteOutcome.Failed(turnOut.errorMessage, turnsUsed)
            }

            if (turnOut.toolCalls.isEmpty()) {
                if (profile.policy.requireCleanLintBeforeComplete && postEditLintHook != null) {
                    val lintCheck = postEditLintHook.checkWorkspaceClean()
                    if (!lintCheck.clean) {
                        val summaryText = "Executor '${slot.executorId}' attempted to complete with unresolved lint diagnostics."
                        val detailText = formatLintResultSummary(lintCheck)
                        val reason = "Lint-clean completion guard failed: ${lintCheck.summary.ifBlank { "${lintCheck.diagnostics.size} diagnostic(s)" }}"
                        listener?.onPlanReviewRequested(summaryText, reason, needsDecision = true)
                        return ExecuteOutcome.ReviewRequested(
                            summary = summaryText,
                            reason = reason,
                            needsDecision = true,
                            partialProgress = buildString {
                                if (progressTranscript.isNotEmpty()) {
                                    append(progressTranscript.toString().trim())
                                    append("\n\n")
                                }
                                append(detailText)
                            },
                            turnsUsed = turnsUsed
                        )
                    }
                }
                val reply = extractLiveThinkingAndReply(turnOut.text, turnOut.reasoning)
                    .visibleReplyText
                    .ifBlank { turnOut.text.trim() }
                return ExecuteOutcome.Completed(responseText = reply, turnsUsed = turnsUsed)
            }

            messages.add(
                AiChatMessage(
                    role = "assistant",
                    content = turnOut.text.takeIf { it.isNotEmpty() },
                    toolCalls = turnOut.toolCalls
                )
            )

            for (tc in turnOut.toolCalls) {
                val toolName = tc.function.name
                val parsedArgs = parsePartialJson(tc.function.arguments)

                if (toolName == TOOL_REQUEST_PLAN_REVIEW) {
                    listener?.onToolEvent(role, tc.id, toolName, "STARTED", args = parsedArgs)
                    val summary = parsedArgs["summary"]?.asString().orEmpty().ifBlank { "Executor requested review." }
                    val reason = parsedArgs["reason"]?.asString().orEmpty().ifBlank { "Executor requested plan review." }
                    val needsDecision = parsedArgs["needsDecision"]?.asBoolean() ?: true
                    val partial = parsedArgs["partialProgress"]?.asString() ?: progressTranscript.toString().takeIf { it.isNotBlank() }
                    listener?.onToolEvent(role, tc.id, toolName, "COMPLETED", args = parsedArgs)
                    listener?.onPlanReviewRequested(summary, reason, needsDecision)
                    return ExecuteOutcome.ReviewRequested(
                        summary = summary,
                        reason = reason,
                        needsDecision = needsDecision,
                        partialProgress = partial,
                        turnsUsed = turnsUsed
                    )
                }

                val signature = "$toolName:${BinaryObjectCodec.valueToJson(parsedArgs)}"
                if (signature == lastToolSignature) {
                    consecutiveIdenticalCount++
                } else {
                    lastToolSignature = signature
                    consecutiveIdenticalCount = 1
                }

                if (consecutiveIdenticalCount >= stallLimit) {
                    val reason = "Stall detected: tool '$toolName' invoked identically $consecutiveIdenticalCount consecutive times."
                    listener?.onToolEvent(role, tc.id, toolName, "STALLED", args = parsedArgs, errorMessage = reason)
                    listener?.onPlanReviewRequested(
                        summary = "Executor '${slot.executorId}' stalled repeating '$toolName'.",
                        reason = reason,
                        needsDecision = true
                    )
                    return ExecuteOutcome.ReviewRequested(
                        summary = "Executor '${slot.executorId}' stalled repeating '$toolName'.",
                        reason = reason,
                        needsDecision = true,
                        partialProgress = progressTranscript.toString().takeIf { it.isNotBlank() },
                        turnsUsed = turnsUsed
                    )
                }

                if (toolName !in allowedRegistryToolNames && "@$toolName" !in allowedRegistryToolNames) {
                    val denied = "Tool '$toolName' is not permitted for permissionProfile=${permissionProfile.name} and mode=${mode.id}."
                    listener?.onToolEvent(role, tc.id, toolName, "REFUSED", args = parsedArgs, errorMessage = denied)
                    messages.add(
                        AiChatMessage(
                            role = "tool",
                            toolCallId = tc.id,
                            name = toolName,
                            content = errorJson(denied)
                        )
                    )
                    continue
                }

                val resolvedToolName = if (toolRegistry.getTool(toolName) != null) toolName else "@$toolName"
                listener?.onToolEvent(role, tc.id, toolName, "STARTED", args = parsedArgs)
                val execOutcome = executeRegistryToolSafelyWithOutcome(
                    role = role,
                    toolCallId = tc.id,
                    toolName = resolvedToolName,
                    args = parsedArgs,
                    excludedPathPatterns = slot.capabilities.excludedPathPatterns
                )
                var resultJson = execOutcome.first
                if (execOutcome.second && postEditLintHook != null && !isReadOnlyTool(resolvedToolName)) {
                    val touchedPaths = extractPathsFromArgs(parsedArgs)
                    val lintResult = postEditLintHook.onPostMutatingTool(resolvedToolName, parsedArgs, touchedPaths)
                    if (!lintResult.clean || lintResult.diagnostics.isNotEmpty() || lintResult.summary.isNotBlank()) {
                        listener?.onToolEvent(
                            role = role,
                            toolCallId = tc.id,
                            toolName = toolName,
                            status = "LINT_DIAGNOSTICS",
                            args = parsedArgs,
                            result = lintResult
                        )
                        resultJson = appendLintFeedback(resultJson, lintResult)
                    }
                }
                if (consecutiveIdenticalCount == stallLimit - 1) {
                    resultJson = appendStallWarning(resultJson, toolName, consecutiveIdenticalCount)
                }
                progressTranscript.append("Tool $toolName -> ${resultJson.take(300)}\n")
                messages.add(
                    AiChatMessage(
                        role = "tool",
                        toolCallId = tc.id,
                        name = toolName,
                        content = resultJson
                    )
                )
            }
        }

        val stepReason = "Reached executor turn limit ($maxTurns) before completion."
        listener?.onPlanReviewRequested(
            summary = "Executor '${slot.executorId}' reached turn limit ($maxTurns).",
            reason = stepReason,
            needsDecision = true
        )
        return ExecuteOutcome.ReviewRequested(
            summary = "Executor '${slot.executorId}' reached turn limit ($maxTurns).",
            reason = stepReason,
            needsDecision = true,
            partialProgress = progressTranscript.toString().takeIf { it.isNotBlank() },
            turnsUsed = turnsUsed
        )
    }

    private suspend fun executeModelTurn(
        role: String,
        client: AbstractAiStreamClient<*>,
        messages: List<AiChatMessage>,
        thinkingLevel: OrchestratorThinkingLevel,
        signal: KNodeAbortSignal
    ): StreamTurnOutput {
        val textBuf = StringBuilder()
        val reasoningBuf = StringBuilder()
        val toolCallsMap = LinkedHashMap<Int, StreamingToolCallEntry>()
        var streamError: String? = null

        client.streamChatCompletionWithEffort(
            messages = messages.toList(),
            reasoningMode = thinkingLevel.toAiReasoningMode(),
            explicitEffortOverride = thinkingLevel.wireValue,
            signal = signal,
            onEvent = { event ->
                when (event) {
                    is AiStreamEvent.Error -> {
                        streamError = event.message
                    }
                    is AiStreamEvent.Done -> Unit
                    is AiStreamEvent.Delta -> {
                        event.reasoningContent?.takeIf { it.isNotEmpty() }?.let { rDelta ->
                            reasoningBuf.append(rDelta)
                            listener?.onThinkingText(role, reasoningBuf.toString(), isFinished = false)
                        }
                        for (tc in event.toolCalls) {
                            val entry = toolCallsMap.getOrPut(tc.index) {
                                val seq = controlLock.withLock { ++toolSeq }
                                val id = tc.id?.takeIf { it.isNotBlank() } ?: "call_${tc.index}_$seq"
                                StreamingToolCallEntry(
                                    index = tc.index,
                                    id = id,
                                    name = tc.function?.name.orEmpty()
                                )
                            }
                            tc.id?.takeIf { it.isNotBlank() }?.let { entry.id = it }
                            tc.function?.name?.takeIf { it.isNotEmpty() }?.let { fnName ->
                                if (entry.name.isEmpty()) {
                                    entry.name = fnName
                                } else if (entry.name != fnName) {
                                    entry.name += fnName
                                }
                            }
                            tc.function?.arguments?.takeIf { it.isNotEmpty() }?.let { chunk ->
                                entry.argumentsBuilder.append(chunk)
                            }
                        }
                        event.content?.takeIf { it.isNotEmpty() }?.let { cDelta ->
                            textBuf.append(cDelta)
                            val split = extractLiveThinkingAndReply(
                                rawAccumulatedContent = textBuf.toString(),
                                explicitReasoningAccumulated = reasoningBuf.toString()
                            )
                            if (split.thinkingText.isNotEmpty()) {
                                listener?.onThinkingText(
                                    role,
                                    split.thinkingText,
                                    isFinished = !split.isThinkingOpen && split.visibleReplyText.isNotEmpty()
                                )
                            }
                            if (split.visibleReplyText.isNotEmpty()) {
                                listener?.onAssistantText(role, split.visibleReplyText, textBuf.toString())
                            }
                        }
                    }
                }
            }
        )

        if (reasoningBuf.isNotEmpty()) {
            listener?.onThinkingText(role, reasoningBuf.toString().trim(), isFinished = true)
        }

        val orderedCalls = toolCallsMap.values
            .sortedBy { it.index }
            .map { entry ->
                val seq = controlLock.withLock { ++toolSeq }
                AiToolCallEntry(
                    id = entry.id.ifBlank { "call_${entry.name}_$seq" },
                    type = "function",
                    function = AiToolCallFunction(
                        name = entry.name,
                        arguments = entry.argumentsBuilder.toString().ifBlank { "{}" }
                    )
                )
            }

        return StreamTurnOutput(
            text = textBuf.toString(),
            reasoning = reasoningBuf.toString(),
            toolCalls = orderedCalls,
            errorMessage = streamError
        )
    }

    private suspend fun executeRegistryToolSafely(
        role: String,
        toolCallId: String,
        toolName: String,
        args: BinaryValue,
        excludedPathPatterns: List<String>
    ): String = executeRegistryToolSafelyWithOutcome(
        role = role,
        toolCallId = toolCallId,
        toolName = toolName,
        args = args,
        excludedPathPatterns = excludedPathPatterns
    ).first

    private suspend fun executeRegistryToolSafelyWithOutcome(
        role: String,
        toolCallId: String,
        toolName: String,
        args: BinaryValue,
        excludedPathPatterns: List<String>
    ): Pair<String, Boolean> {
        val excludedHit = findExcludedPathInArgs(args, excludedPathPatterns)
        if (excludedHit != null) {
            val errMsg = "ERR_PATH_EXCLUDED: Path '$excludedHit' matches excludedPathPatterns for this executor."
            listener?.onToolEvent(role, toolCallId, toolName, "FAILED", args = args, errorMessage = errMsg)
            return errorJson(errMsg) to false
        }
        return try {
            val res = toolRegistry.executeTool(toolName, state, args)
            listener?.onToolEvent(role, toolCallId, toolName, "COMPLETED", args = args, result = res)
            val payload = when (res) {
                null -> "null"
                is BinaryValue -> BinaryObjectCodec.valueToJson(res)
                is String -> BinaryObjectCodec.encodeToJson(res)
                else -> BinaryObjectCodec.encodeToJson(res)
            }
            payload to true
        } catch (err: Throwable) {
            if (err is CancellationException || err is Error) throw err
            val msg = err.message ?: err.toString()
            listener?.onToolEvent(role, toolCallId, toolName, "FAILED", args = args, errorMessage = msg)
            errorJson(msg) to false
        }
    }

    private suspend fun probeExecutorAvailability(): Map<String, Boolean> {
        val map = LinkedHashMap<String, Boolean>()
        for (slot in profile.executorPool) {
            val available = if (!slot.enabled) {
                false
            } else {
                try {
                    clientResolver.isExecutorAvailable(slot)
                } catch (err: Throwable) {
                    if (err is CancellationException || err is Error) throw err
                    KNodeModuleAccess.logger.warn(
                        "Availability probe failed for executor '${slot.executorId}':",
                        err.message ?: err.toString()
                    )
                    false
                }
            }
            map[slot.executorId] = available
        }
        return map
    }

    private fun resolveAndValidatePlanDecision(
        args: BinaryValue,
        availabilityMap: Map<String, Boolean>
    ): ValidatedPlanResolution {
        val plan = args["plan"]?.asString()?.trim().orEmpty()
        if (plan.isEmpty()) {
            return ValidatedPlanResolution(errorMessage = "exit_plan_mode requires non-blank 'plan'.")
        }
        val requestedExecId = args["executorId"]?.asString()?.trim().orEmpty()
        if (requestedExecId.isEmpty()) {
            return ValidatedPlanResolution(errorMessage = "exit_plan_mode requires non-blank 'executorId'.")
        }
        val routingReason = args["routingReason"]?.asString()?.trim().orEmpty()
        val requestedModeRaw = args["executorMode"]?.asString()?.trim()?.takeIf { it.isNotEmpty() }
            ?: OrchestratorExecutorMode.DEFAULT_PROGRAMMER_MODE_ID
        val resolvedMode = OrchestratorModeRegistry.getMode(requestedModeRaw)
            ?: return ValidatedPlanResolution(
                errorMessage = "Unknown executorMode '$requestedModeRaw'. Registered modes: ${
                    OrchestratorModeRegistry.allModes().joinToString(", ") { it.id }
                }."
            )

        val permRaw = args["permissionProfile"]?.asString()?.trim()?.uppercase().orEmpty()
        val permissionProfile = if (permRaw.isEmpty()) {
            resolvedMode.defaultPermissionProfile
        } else {
            OrchestratorPermissionProfile.entries.firstOrNull { it.name == permRaw }
                ?: return ValidatedPlanResolution(errorMessage = "Unknown permissionProfile '$permRaw'.")
        }

        val reqLevelRaw = args["executorThinkingLevel"]?.asString()
        val reqThinkingLevel = OrchestratorThinkingLevel.fromWireValue(reqLevelRaw)
            ?: OrchestratorThinkingLevel.NONE

        val (resolvedSlot, effectiveReason) = resolveExecutorWithFallback(
            requestedExecId = requestedExecId,
            requiredModeId = resolvedMode.id,
            availabilityMap = availabilityMap,
            baseReason = routingReason
        )
        if (resolvedSlot == null) {
            return ValidatedPlanResolution(errorMessage = effectiveReason)
        }

        if (permissionProfile !in resolvedSlot.capabilities.allowedPermissionProfiles) {
            return ValidatedPlanResolution(
                errorMessage = "Executor '${resolvedSlot.executorId}' does not permit permissionProfile '${permissionProfile.name}'."
            )
        }

        val excludedMatch = findExcludedPathInText(plan, resolvedSlot.capabilities.excludedPathPatterns)
        if (excludedMatch != null) {
            return ValidatedPlanResolution(
                errorMessage = "Plan references excluded path '$excludedMatch' forbidden for executor '${resolvedSlot.executorId}'."
            )
        }

        val clampedThinking = clampThinkingLevel(reqThinkingLevel, resolvedSlot.supportedThinkingLevels)
        val reviewAfterSteps = args["reviewAfterSteps"]?.takeIf { !it.isNull }?.asInt()?.takeIf { it > 0 }

        val rawSubTasks = args["subTasks"]?.takeIf { it.isArray }?.arrayElements.orEmpty()
        val subTasks = mutableListOf<OrchestratorSubTaskRoute>()
        for ((idx, item) in rawSubTasks.withIndex()) {
            val subId = item["id"]?.asString()?.trim()?.takeIf { it.isNotEmpty() } ?: "sub_${idx + 1}"
            val subTitle = item["title"]?.asString()?.trim()?.takeIf { it.isNotEmpty() } ?: subId
            val subPlan = item["plan"]?.asString()?.trim().orEmpty()
            if (subPlan.isEmpty()) {
                return ValidatedPlanResolution(errorMessage = "subTasks[$idx] ('$subId') requires non-blank 'plan'.")
            }
            val subModeRaw = item["executorMode"]?.asString()?.trim()?.takeIf { it.isNotEmpty() }
                ?: resolvedMode.id
            val subMode = OrchestratorModeRegistry.getMode(subModeRaw)
                ?: return ValidatedPlanResolution(errorMessage = "subTasks[$idx] references unknown executorMode '$subModeRaw'.")
            val subExecId = item["executorId"]?.asString()?.trim()?.takeIf { it.isNotEmpty() }
                ?: resolvedSlot.executorId
            val (subSlot, subErr) = resolveExecutorWithFallback(
                requestedExecId = subExecId,
                requiredModeId = subMode.id,
                availabilityMap = availabilityMap,
                baseReason = ""
            )
            if (subSlot == null) {
                return ValidatedPlanResolution(errorMessage = "subTasks[$idx]: $subErr")
            }
            val subPermRaw = item["permissionProfile"]?.asString()?.trim()?.uppercase().orEmpty()
            val subPerm = if (subPermRaw.isEmpty()) {
                subMode.defaultPermissionProfile
            } else {
                OrchestratorPermissionProfile.entries.firstOrNull { it.name == subPermRaw }
                    ?: return ValidatedPlanResolution(errorMessage = "subTasks[$idx] unknown permissionProfile '$subPermRaw'.")
            }
            if (subPerm !in subSlot.capabilities.allowedPermissionProfiles) {
                return ValidatedPlanResolution(
                    errorMessage = "subTasks[$idx] executor '${subSlot.executorId}' does not allow '${subPerm.name}'."
                )
            }
            val subExcl = findExcludedPathInText(subPlan, subSlot.capabilities.excludedPathPatterns)
            if (subExcl != null) {
                return ValidatedPlanResolution(
                    errorMessage = "subTasks[$idx] references excluded path '$subExcl' for executor '${subSlot.executorId}'."
                )
            }
            val subLevel = clampThinkingLevel(
                OrchestratorThinkingLevel.fromWireValue(item["executorThinkingLevel"]?.asString())
                    ?: OrchestratorThinkingLevel.NONE,
                subSlot.supportedThinkingLevels
            )
            subTasks.add(
                OrchestratorSubTaskRoute(
                    id = subId,
                    title = subTitle,
                    plan = subPlan,
                    executorId = subSlot.executorId,
                    executorThinkingLevel = subLevel,
                    permissionProfile = subPerm,
                    executorMode = subMode.id
                )
            )
        }

        val decision = OrchestratorPlanDecision(
            plan = plan,
            executorId = resolvedSlot.executorId,
            executorThinkingLevel = clampedThinking,
            routingReason = effectiveReason,
            permissionProfile = permissionProfile,
            reviewAfterSteps = reviewAfterSteps,
            subTasks = subTasks,
            executorMode = resolvedMode.id
        )
        return ValidatedPlanResolution(decision = decision, primarySlot = resolvedSlot)
    }

    private fun resolveExecutorWithFallback(
        requestedExecId: String,
        requiredModeId: String,
        availabilityMap: Map<String, Boolean>,
        baseReason: String
    ): Pair<OrchestratorExecutorSlot?, String> {
        val requested = profile.executorPool.firstOrNull { it.executorId == requestedExecId }
            ?: return null to "Unknown executorId '$requestedExecId'."

        val isRequestedAvailable = requested.enabled && (availabilityMap[requested.executorId] == true)
        if (isRequestedAvailable) {
            if (!requested.supportsMode(requiredModeId)) {
                return null to "Executor '${requested.executorId}' does not support executorMode '$requiredModeId'. Supported modes: ${requested.supportedModes.joinToString(", ")}."
            }
            return requested to baseReason
        }

        val candidateIds = listOfNotNull(
            requested.fallbackExecutorId,
            profile.policy.defaultFallbackExecutorId
        ).distinct()
        for (fbId in candidateIds) {
            val fb = profile.executorPool.firstOrNull { it.executorId == fbId } ?: continue
            if (fb.enabled && (availabilityMap[fb.executorId] == true) && fb.supportsMode(requiredModeId)) {
                val reasonSuffix = " [Fallback from unavailable '${requested.executorId}' to '${fb.executorId}']"
                return fb to (baseReason + reasonSuffix).trim()
            }
        }
        return null to "Executor '$requestedExecId' is disabled or unavailable and no compatible fallback executor is available for mode '$requiredModeId'."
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

    private fun buildPlannerSystemPrompt(
        currentThinking: OrchestratorThinkingLevel,
        availabilityMap: Map<String, Boolean>
    ): String = buildString {
        val custom = profile.planner.systemPromptOverride?.trim().orEmpty()
        if (custom.isNotEmpty()) {
            append(custom)
            append("\n\n")
        }
        append("You are the Tier-1 Adaptive-Thinking Planner in Plan Mode (read-only).\n")
        append("Current Planner Thinking Level: ${currentThinking.wireValue}\n")
        append("Supported Planner Thinking Levels: ${profile.planner.supportedThinkingLevels.joinToString(", ") { it.wireValue }}\n\n")
        append("Rules:\n")
        append("1. You may ONLY call read-only discovery tools, `set_thinking_level`, or `exit_plan_mode`.\n")
        append("2. Call `set_thinking_level` to escalate or reduce your own reasoning effort when needed.\n")
        append("3. Call `exit_plan_mode` to route execution to an enabled & available Tier-2 Executor with an appropriate `executorMode`, `executorThinkingLevel`, and `permissionProfile`.\n")
        append("4. If no execution is needed, respond directly with your final answer.\n\n")

        append("## Available Executor Modes\n")
        for (mode in OrchestratorModeRegistry.allModes()) {
            append("- `${mode.id}` (${mode.displayName}): ${mode.description}")
            if (mode.supportedTargets.isNotEmpty()) {
                append(" | targets=${mode.supportedTargets.joinToString(",")}")
            }
            if (mode.allowedToolNames.isNotEmpty()) {
                append(" | allowedTools=${mode.allowedToolNames.joinToString(",")}")
            }
            if (mode.allowedToolCategories.isNotEmpty()) {
                append(" | allowedCategories=${mode.allowedToolCategories.joinToString(",") { it.value }}")
            }
            append(" | defaultPermission=${mode.defaultPermissionProfile.name}\n")
        }

        append("\n## Executor Pool Catalog\n")
        for (slot in profile.executorPool) {
            val available = availabilityMap[slot.executorId] == true
            val modesStr = if (slot.supportedModes.isEmpty()) "ALL" else slot.supportedModes.joinToString(",")
            append("- `${slot.executorId}` (${slot.displayName})")
            append(" | provider=${slot.providerType}:${slot.modelId}")
            append(" | enabled=${slot.enabled} | available=$available")
            append(" | complexity=${slot.complexityTier.name} | cost=${slot.costTier.name}")
            append(" | thinking=[${slot.supportedThinkingLevels.joinToString(",") { it.wireValue }}]")
            append(" | modes=[$modesStr]")
            append(" | toolCalling=${slot.capabilities.supportsToolCalling}")
            append(" | vision=${slot.capabilities.supportsVision}")
            append(" | maxCtx=${slot.capabilities.maxContextTokens}")
            append(" | permissions=[${slot.capabilities.allowedPermissionProfiles.joinToString(",") { it.name }}]")
            if (slot.capabilities.excludedPathPatterns.isNotEmpty()) {
                append(" | excludedPaths=[${slot.capabilities.excludedPathPatterns.joinToString(",")}]")
            }
            append(" | priority=${slot.capabilities.priorityWeight}")
            if (!slot.fallbackExecutorId.isNullOrBlank()) {
                append(" | fallback=${slot.fallbackExecutorId}")
            }
            append("\n  Routing: ${slot.routingDescription}\n")
        }
    }

    private fun buildExecutorSystemPrompt(
        slot: OrchestratorExecutorSlot,
        permissionProfile: OrchestratorPermissionProfile,
        mode: OrchestratorExecutorMode,
        planText: String
    ): String = buildString {
        val custom = slot.systemPromptOverride?.trim().orEmpty()
        if (custom.isNotEmpty()) {
            append(custom)
            append("\n\n")
        }
        append("You are Tier-2 Executor '${slot.displayName}' (${slot.executorId}) running in mode '${mode.id}' (${mode.displayName}) with permissionProfile=${permissionProfile.name}.\n")
        if (mode.systemPromptAddon.isNotBlank()) {
            append("\n")
            append(mode.systemPromptAddon.trim())
            append("\n")
        }
        append("\nIf you encounter ambiguity, missing permissions, or an unforeseen blocker, call `request_plan_review` immediately instead of guessing.\n")
        append("Approved Plan:\n$planText")
    }

    private fun buildPlannerToolSchemas(): List<OpenAiToolSchema> {
        val readOnlySchemas = toolRegistry.getActiveTools(state)
            .filter { isReadOnlyTool(it.name) }
            .map { it.toOpenAiSchema() }
        return readOnlySchemas + listOf(setThinkingLevelSchema(), exitPlanModeSchema())
    }

    private fun buildExecutorToolSchemas(
        slot: OrchestratorExecutorSlot,
        permissionProfile: OrchestratorPermissionProfile,
        mode: OrchestratorExecutorMode
    ): List<OpenAiToolSchema> {
        if (!slot.capabilities.supportsToolCalling) {
            return emptyList()
        }
        val registrySchemas = computeAllowedExecutorRegistryTools(slot, permissionProfile, mode)
            .map { it.toOpenAiSchema() }
        return registrySchemas + listOf(requestPlanReviewSchema())
    }

    private fun computeAllowedExecutorRegistryTools(
        slot: OrchestratorExecutorSlot,
        permissionProfile: OrchestratorPermissionProfile,
        mode: OrchestratorExecutorMode
    ): List<Tool<TContext>> {
        if (!slot.capabilities.supportsToolCalling || permissionProfile == OrchestratorPermissionProfile.PROMPT_ONLY) {
            return emptyList()
        }
        val active = toolRegistry.getActiveTools(state)
        val byPerm = when (permissionProfile) {
            OrchestratorPermissionProfile.PROMPT_ONLY -> emptyList()
            OrchestratorPermissionProfile.READ_ONLY -> active.filter { isReadOnlyTool(it.name) }
            OrchestratorPermissionProfile.EDIT -> active.filter { isEditOrReadTool(it.name) }
            OrchestratorPermissionProfile.FULL -> active
        }
        return byPerm.filter { tool ->
            val rawName = tool.name
            val cleanName = rawName.removePrefix("@")
            val nameOk = mode.allowedToolNames.isEmpty() ||
                rawName in mode.allowedToolNames ||
                cleanName in mode.allowedToolNames
            val cat = resolveToolCategory(rawName)
            val catOk = mode.allowedToolCategories.isEmpty() ||
                (cat != null && cat in mode.allowedToolCategories)
            nameOk && catOk
        }
    }

    private fun isAllowedPlannerRegistryTool(name: String): Boolean {
        val resolved = when {
            toolRegistry.getTool(name) != null -> name
            toolRegistry.getTool("@$name") != null -> "@$name"
            else -> return false
        }
        val active = toolRegistry.getActiveToolNames(state)
        return resolved in active && isReadOnlyTool(resolved)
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
        if (toolName.startsWith("@")) return true
        val lower = toolName.removePrefix("@").lowercase()
        return READ_ONLY_PREFIXES.any { lower.startsWith(it) }
    }

    private fun isEditOrReadTool(toolName: String): Boolean {
        if (isReadOnlyTool(toolName)) return true
        val cat = resolveToolCategory(toolName)
        if (cat == AiToolCategory.SYSTEM || cat == AiToolCategory.AGENT) return false
        val lower = toolName.removePrefix("@").lowercase()
        if (FULL_ONLY_PREFIXES.any { lower.startsWith(it) }) return false
        return cat == null || cat in EDIT_CATEGORIES
    }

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

    private fun formatLintResultSummary(lintResult: OrchestratorPostEditLintResult): String = buildString {
        append("[POST-EDIT LINT DIAGNOSTICS]\n")
        if (lintResult.summary.isNotBlank()) {
            append("Summary: ${lintResult.summary}\n")
        }
        for (diag in lintResult.diagnostics) {
            append("- [${diag.severity}] ${diag.filePath}:${diag.line}:${diag.column} ${diag.message}")
            if (!diag.code.isNullOrBlank()) {
                append(" (${diag.code})")
            }
            append('\n')
        }
    }.trim()

    private fun findExcludedPathInArgs(args: BinaryValue, patterns: List<String>): String? {
        if (patterns.isEmpty()) return null
        val pathKeys = setOf("path", "file", "filepath", "targetpath", "dir", "directory", "uri", "source", "destination", "paths")
        for ((k, v) in args.mapEntries) {
            if (k.lowercase() in pathKeys) {
                if (v.isString) {
                    val str = v.asString().orEmpty()
                    if (matchesAnyPattern(str, patterns)) return str
                } else if (v.isArray) {
                    for (el in v.arrayElements) {
                        val str = el.asString().orEmpty()
                        if (str.isNotEmpty() && matchesAnyPattern(str, patterns)) return str
                    }
                }
            }
        }
        return null
    }

    private fun findExcludedPathInText(text: String, patterns: List<String>): String? {
        if (patterns.isEmpty() || text.isBlank()) return null
        val tokens = text.split(' ', '\n', '\r', '\t', ',', ';', '"', '\'', '`', '(', ')')
        for (rawTok in tokens) {
            val tok = rawTok.trim()
            if (tok.isEmpty()) continue
            if (matchesAnyPattern(tok, patterns)) {
                return tok
            }
        }
        return null
    }

    private fun matchesAnyPattern(candidate: String, patterns: List<String>): Boolean {
        val norm = candidate.replace('\\', '/')
        for (rawPat in patterns) {
            val pat = rawPat.trim().replace('\\', '/')
            if (pat.isEmpty()) continue
            if (globToRegex(pat).matches(norm)) return true
            val fileName = norm.substringAfterLast('/')
            if ('/' !in pat && globToRegex(pat).matches(fileName)) return true
        }
        return false
    }

    private fun globToRegex(glob: String): Regex {
        val sb = StringBuilder("^")
        var i = 0
        while (i < glob.length) {
            val ch = glob[i]
            when {
                ch == '*' && i + 1 < glob.length && glob[i + 1] == '*' -> {
                    sb.append(".*")
                    i += 2
                    if (i < glob.length && glob[i] == '/') i++
                }
                ch == '*' -> {
                    sb.append("[^/]*")
                    i++
                }
                ch == '?' -> {
                    sb.append("[^/]")
                    i++
                }
                ch in ".+^$[]{}()|\\" -> {
                    sb.append('\\').append(ch)
                    i++
                }
                else -> {
                    sb.append(ch)
                    i++
                }
            }
        }
        sb.append('$')
        return Regex(sb.toString())
    }

    private fun appendStallWarning(resultJson: String, toolName: String, count: Int): String {
        val warning = "[WARNING: Identical tool call '$toolName' repeated $count times; one more identical call will trigger automatic plan review.]"
        return BinaryObjectCodec.valueToJson(
            BinaryValue.ofObject(
                linkedMapOf(
                    "result" to BinaryValue.ofString(resultJson),
                    "warning" to BinaryValue.ofString(warning)
                )
            )
        )
    }

    private fun errorJson(message: String): String =
        BinaryObjectCodec.valueToJson(
            BinaryValue.ofObject(
                linkedMapOf(
                    "ok" to BinaryValue.ofBoolean(false),
                    "error" to BinaryValue.ofString(message)
                )
            )
        )

    private fun transitionPhase(nextPhase: OrchestratorPhase) {
        val prev = currentPhase
        if (prev != nextPhase) {
            currentPhase = nextPhase
            listener?.onPhaseChanged(prev, nextPhase)
        }
    }

    private fun finishCancelled(
        planHistory: List<OrchestratorPlanDecision>,
        executedTurns: Int,
        plannerThinkingChanges: Int
    ): OrchestratorRunResult {
        transitionPhase(OrchestratorPhase.CANCELLED)
        val result = OrchestratorRunResult(
            phase = OrchestratorPhase.CANCELLED,
            finalResponse = "",
            planHistory = planHistory.toList(),
            executedTurns = executedTurns,
            plannerThinkingChanges = plannerThinkingChanges,
            totalInputTokens = 0,
            totalOutputTokens = 0,
            errorMessage = "Orchestration cancelled"
        )
        listener?.onCompleted(result)
        return result
    }

    private fun finishFailed(
        message: String,
        planHistory: List<OrchestratorPlanDecision>,
        executedTurns: Int,
        plannerThinkingChanges: Int
    ): OrchestratorRunResult {
        transitionPhase(OrchestratorPhase.FAILED)
        listener?.onError(message)
        val result = OrchestratorRunResult(
            phase = OrchestratorPhase.FAILED,
            finalResponse = "",
            planHistory = planHistory.toList(),
            executedTurns = executedTurns,
            plannerThinkingChanges = plannerThinkingChanges,
            totalInputTokens = 0,
            totalOutputTokens = 0,
            errorMessage = message
        )
        listener?.onCompleted(result)
        return result
    }

    private fun setThinkingLevelSchema(): OpenAiToolSchema = OpenAiToolSchema(
        type = "function",
        function = OpenAiToolFunction(
            name = TOOL_SET_THINKING_LEVEL,
            description = "Adjust the Planner's own reasoning/thinking effort level for subsequent turns.",
            parameters = OpenAiToolFunctionParameters(
                type = "object",
                properties = linkedMapOf(
                    "level" to BinaryValue.ofObject(
                        mapOf(
                            "type" to BinaryValue.ofString("string"),
                            "enum" to BinaryValue.ofArray(
                                profile.planner.supportedThinkingLevels.map { BinaryValue.ofString(it.wireValue) }
                            )
                        )
                    ),
                    "reason" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string")))
                ),
                required = listOf("level", "reason")
            )
        )
    )

    private fun exitPlanModeSchema(): OpenAiToolSchema = OpenAiToolSchema(
        type = "function",
        function = OpenAiToolFunction(
            name = TOOL_EXIT_PLAN_MODE,
            description = "Exit Plan Mode and route execution to an enabled & available Tier-2 Executor (or parallel sub-tasks).",
            parameters = OpenAiToolFunctionParameters(
                type = "object",
                properties = linkedMapOf(
                    "plan" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string"))),
                    "executorId" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string"))),
                    "executorThinkingLevel" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string"))),
                    "routingReason" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string"))),
                    "permissionProfile" to BinaryValue.ofObject(
                        mapOf(
                            "type" to BinaryValue.ofString("string"),
                            "enum" to BinaryValue.ofArray(
                                OrchestratorPermissionProfile.entries.map { BinaryValue.ofString(it.name) }
                            )
                        )
                    ),
                    "executorMode" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string"))),
                    "reviewAfterSteps" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("integer"))),
                    "subTasks" to BinaryValue.ofObject(
                        mapOf(
                            "type" to BinaryValue.ofString("array"),
                            "items" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("object")))
                        )
                    )
                ),
                required = listOf("plan", "executorId", "executorThinkingLevel", "routingReason", "permissionProfile")
            )
        )
    )

    private fun requestPlanReviewSchema(): OpenAiToolSchema = OpenAiToolSchema(
        type = "function",
        function = OpenAiToolFunction(
            name = TOOL_REQUEST_PLAN_REVIEW,
            description = "Hand control back to the Tier-1 Planner when encountering blockers, ambiguity, or needing re-routing.",
            parameters = OpenAiToolFunctionParameters(
                type = "object",
                properties = linkedMapOf(
                    "summary" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string"))),
                    "reason" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string"))),
                    "needsDecision" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("boolean"))),
                    "partialProgress" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string")))
                ),
                required = listOf("summary", "reason", "needsDecision")
            )
        )
    )

    companion object {
        const val TOOL_SET_THINKING_LEVEL: String = "set_thinking_level"
        const val TOOL_EXIT_PLAN_MODE: String = "exit_plan_mode"
        const val TOOL_REQUEST_PLAN_REVIEW: String = "request_plan_review"

        private val READ_ONLY_PREFIXES = listOf(
            "read_", "list_", "get_", "find_", "search_", "grep_", "inspect_", "view_", "stat_", "lookup"
        )
        private val FULL_ONLY_PREFIXES = listOf(
            "run_", "exec_", "shell_", "bash_", "cmd_", "system_", "delete_", "rm_"
        )
        private val EDIT_CATEGORIES = setOf(
            AiToolCategory.INSPECT,
            AiToolCategory.FILE,
            AiToolCategory.CODE,
            AiToolCategory.CANVAS,
            AiToolCategory.LAYER,
            AiToolCategory.VECTOR,
            AiToolCategory.RASTER,
            AiToolCategory.FILTER,
            AiToolCategory.SHARED_OBJECT,
            AiToolCategory.LIBRARY,
            AiToolCategory.ANIMATION
        )
    }
}
