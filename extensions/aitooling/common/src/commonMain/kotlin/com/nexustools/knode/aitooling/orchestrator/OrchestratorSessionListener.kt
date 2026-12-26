package com.nexustools.knode.aitooling.orchestrator

import com.nexustools.knode.codecs.BinaryValue

/**
 * Event listener receiving phase transitions, adaptive thinking updates, executor routing,
 * streaming deltas, tool activity, sub-task progress, and completion notifications from
 * [OrchestratorSessionEngine].
 */
interface OrchestratorSessionListener {
    fun onPhaseChanged(oldPhase: OrchestratorPhase, newPhase: OrchestratorPhase) {}

    fun onPlannerThinkingLevelChanged(
        oldLevel: OrchestratorThinkingLevel,
        newLevel: OrchestratorThinkingLevel,
        reason: String
    ) {}

    fun onPlanProposed(decision: OrchestratorPlanDecision) {}

    fun onExecutorSelected(
        executorId: String,
        displayName: String,
        thinkingLevel: OrchestratorThinkingLevel,
        reason: String,
        executorMode: String = OrchestratorExecutorMode.DEFAULT_PROGRAMMER_MODE_ID
    ) {}

    fun onAssistantText(role: String, visibleText: String, rawText: String) {}

    fun onThinkingText(role: String, thinkingText: String, isFinished: Boolean) {}

    fun onToolEvent(
        role: String,
        toolCallId: String,
        toolName: String,
        status: String,
        args: BinaryValue? = null,
        result: Any? = null,
        errorMessage: String? = null
    ) {}

    fun onPlanReviewRequested(summary: String, reason: String, needsDecision: Boolean) {}

    fun onSubTaskUpdate(subTaskId: String, title: String, status: String, detail: String? = null) {}

    fun onCompleted(result: OrchestratorRunResult) {}

    fun onError(errorMessage: String) {}
}
