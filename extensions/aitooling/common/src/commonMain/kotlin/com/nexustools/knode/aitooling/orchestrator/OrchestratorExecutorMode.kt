package com.nexustools.knode.aitooling.orchestrator

import com.nexustools.knode.aitooling.tools.AiToolCategory

/**
 * Specialized execution mode descriptor defining tool filters, prompt add-ons, target
 * compatibility, and default permission profile for an executor invocation.
 */
data class OrchestratorExecutorMode(
    val id: String,
    val displayName: String,
    val description: String = "",
    val supportedTargets: Set<String> = emptySet(),
    val allowedToolNames: Set<String> = emptySet(),
    val allowedToolCategories: Set<AiToolCategory> = emptySet(),
    val systemPromptAddon: String = "",
    val defaultPermissionProfile: OrchestratorPermissionProfile = OrchestratorPermissionProfile.EDIT,
    val pluginId: String? = null
) {
    companion object {
        const val DEFAULT_PROGRAMMER_MODE_ID: String = "programmer"
        const val HACANVAS_MODE_ID: String = "hacanvas"
        const val GAMEEDITOR_MODE_ID: String = "gameeditor"
    }
}
