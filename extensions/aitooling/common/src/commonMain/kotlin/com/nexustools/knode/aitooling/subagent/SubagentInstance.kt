package com.nexustools.knode.aitooling.subagent

import com.nexustools.knode.aitooling.orchestrator.OrchestratorThinkingLevel
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Live runtime state and transcript record of an invoked subagent conversation.
 */
class SubagentInstance(
    val conversationId: String,
    val parentConversationId: String,
    val typeName: String,
    val role: String,
    initialState: SubagentState,
    val executorId: String,
    val thinkingLevel: OrchestratorThinkingLevel,
    val executorMode: String,
    val workspaceMode: SubagentWorkspaceMode,
    val abortController: KNodeAbortController,
    val depth: Int = 1
) {
    private val lock = KNodePlatformLock()
    private var currentState: SubagentState = initialState
    private val mutableTranscript = mutableListOf<SubagentTranscriptEntry>()
    private var currentUsage: SubagentTokenUsage = SubagentTokenUsage()
    private var currentError: String? = null

    val state: SubagentState
        get() = lock.withLock { currentState }

    val transcriptEntries: List<SubagentTranscriptEntry>
        get() = lock.withLock { mutableTranscript.toList() }

    val tokenUsage: SubagentTokenUsage
        get() = lock.withLock { currentUsage }

    val errorMessage: String?
        get() = lock.withLock { currentError }

    fun updateState(next: SubagentState, error: String? = null) {
        lock.withLock {
            currentState = next
            if (error != null) {
                currentError = error
            }
        }
    }

    fun appendTranscript(entry: SubagentTranscriptEntry) {
        lock.withLock {
            mutableTranscript.add(entry)
        }
    }

    fun addTokenUsage(inputDelta: Int, outputDelta: Int) {
        lock.withLock {
            currentUsage = SubagentTokenUsage(
                inputTokens = currentUsage.inputTokens + inputDelta.coerceAtLeast(0),
                outputTokens = currentUsage.outputTokens + outputDelta.coerceAtLeast(0)
            )
        }
    }
}
