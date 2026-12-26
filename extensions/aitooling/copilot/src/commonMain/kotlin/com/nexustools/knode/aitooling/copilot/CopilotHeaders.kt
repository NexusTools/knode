package com.nexustools.knode.aitooling.copilot

import com.nexustools.knode.aitooling.providers.AiChatMessage
import com.nexustools.knode.aitooling.providers.AiStreamRequestPayload
import com.nexustools.knode.aitooling.providers.ChatHistoryItem
import com.nexustools.knode.aitooling.providers.MultiProviderClientConfig

internal object CopilotHeaders {
    const val DEFAULT_EDITOR_VERSION: String = "vscode/1.99.0"
    const val DEFAULT_EDITOR_PLUGIN_VERSION: String = "copilot-chat/0.26.0"
    const val INTEGRATION_ID: String = "vscode-chat"
    const val INTENT_CONVERSATION_PANEL: String = "conversation-panel"
    const val GITHUB_API_VERSION: String = "2025-05-01"

    fun buildChatHeaders(
        copilotToken: String,
        isAgentInitiator: Boolean,
        hasVisionContent: Boolean,
        stream: Boolean,
        editorVersion: String = DEFAULT_EDITOR_VERSION,
        editorPluginVersion: String = DEFAULT_EDITOR_PLUGIN_VERSION
    ): Map<String, String> {
        val headers = linkedMapOf(
            "Authorization" to "Bearer $copilotToken",
            "Content-Type" to "application/json",
            "Accept" to if (stream) "text/event-stream" else "application/json",
            "Copilot-Integration-Id" to INTEGRATION_ID,
            "Editor-Version" to editorVersion,
            "Editor-Plugin-Version" to editorPluginVersion,
            "Openai-Intent" to INTENT_CONVERSATION_PANEL,
            "X-GitHub-Api-Version" to GITHUB_API_VERSION,
            "X-Initiator" to if (isAgentInitiator) "agent" else "user"
        )
        if (hasVisionContent) {
            headers["Copilot-Vision-Request"] = "true"
        }
        return headers
    }

    fun buildModelsHeaders(
        copilotToken: String,
        editorVersion: String = DEFAULT_EDITOR_VERSION,
        editorPluginVersion: String = DEFAULT_EDITOR_PLUGIN_VERSION
    ): Map<String, String> = linkedMapOf(
        "Authorization" to "Bearer $copilotToken",
        "Accept" to "application/json",
        "Copilot-Integration-Id" to INTEGRATION_ID,
        "Editor-Version" to editorVersion,
        "Editor-Plugin-Version" to editorPluginVersion,
        "Openai-Intent" to INTENT_CONVERSATION_PANEL,
        "X-GitHub-Api-Version" to GITHUB_API_VERSION
    )

    fun isAgentInitiator(payload: AiStreamRequestPayload, config: MultiProviderClientConfig): Boolean {
        val explicit = config.extra["copilotInitiator"]?.asString()?.trim()?.lowercase()
        if (explicit == "agent") return true
        if (explicit == "user") return false
        return inferAgentInitiator(payload.messages)
    }

    fun inferAgentInitiator(messages: List<AiChatMessage>): Boolean {
        val last = messages.lastOrNull() ?: return false
        return last.role == "tool" || last.role == "assistant"
    }

    fun hasVisionContent(messages: List<AiChatMessage>): Boolean =
        messages.any { msg ->
            if (msg.images.isNotEmpty()) return@any true
            val content = msg.content ?: return@any false
            content.contains("\"image_url\"") || content.contains("data:image/")
        }

    fun hasVisionHistory(history: List<ChatHistoryItem>): Boolean =
        history.any { item ->
            item.images.isNotEmpty() || item.text.contains("data:image/")
        }
}
