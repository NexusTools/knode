package com.nexustools.knode.aitooling.orchestrator

import com.nexustools.knode.aitooling.tools.AiToolCategory
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Thread-safe registry of [OrchestratorExecutorMode]s, pre-populated with built-in
 * `"programmer"` and `"hacanvas"` modes and extensible dynamically by plugins (e.g. `"gameeditor"`
 * or `.jdp` extension modes) at runtime.
 */
object OrchestratorModeRegistry {
    private val lock = KNodePlatformLock()
    private val modes = LinkedHashMap<String, OrchestratorExecutorMode>()

    val defaultProgrammerMode: OrchestratorExecutorMode = OrchestratorExecutorMode(
        id = OrchestratorExecutorMode.DEFAULT_PROGRAMMER_MODE_ID,
        displayName = "Programmer",
        description = "General-purpose software engineering, inspection, code editing, and tool execution.",
        supportedTargets = emptySet(),
        allowedToolNames = emptySet(),
        allowedToolCategories = emptySet(),
        systemPromptAddon = "",
        defaultPermissionProfile = OrchestratorPermissionProfile.EDIT,
        pluginId = null
    )

    val defaultHaCanvasMode: OrchestratorExecutorMode = OrchestratorExecutorMode(
        id = OrchestratorExecutorMode.HACANVAS_MODE_ID,
        displayName = "HA Canvas",
        description = "Visual vector/raster/animation canvas editing and layout manipulation.",
        supportedTargets = setOf("hacanvas", "desktop"),
        allowedToolNames = emptySet(),
        allowedToolCategories = setOf(
            AiToolCategory.INSPECT,
            AiToolCategory.CANVAS,
            AiToolCategory.LAYER,
            AiToolCategory.VECTOR,
            AiToolCategory.RASTER,
            AiToolCategory.FILTER,
            AiToolCategory.SHARED_OBJECT,
            AiToolCategory.LIBRARY,
            AiToolCategory.ANIMATION
        ),
        systemPromptAddon = "",
        defaultPermissionProfile = OrchestratorPermissionProfile.EDIT,
        pluginId = null
    )

    init {
        resetToDefaults()
    }

    fun register(mode: OrchestratorExecutorMode) {
        registerMode(mode)
    }

    fun unregister(id: String): OrchestratorExecutorMode? = unregisterMode(id)

    fun registerMode(mode: OrchestratorExecutorMode) {
        val key = mode.id.trim().lowercase()
        if (key.isEmpty()) {
            throw KNodeException(
                message = "OrchestratorExecutorMode id must not be blank",
                code = "ERR_INVALID_ORCHESTRATOR_MODE"
            )
        }
        lock.withLock {
            modes[key] = mode.copy(id = key)
        }
    }

    fun unregisterMode(id: String): OrchestratorExecutorMode? {
        val key = id.trim().lowercase()
        if (key.isEmpty()) return null
        return lock.withLock {
            modes.remove(key)
        }
    }

    fun getMode(id: String): OrchestratorExecutorMode? {
        val key = id.trim().lowercase()
        if (key.isEmpty()) return null
        return lock.withLock {
            modes[key]
        }
    }

    fun modesForTarget(target: String): List<OrchestratorExecutorMode> {
        val cleaned = target.trim()
        return lock.withLock {
            modes.values.filter { mode ->
                mode.supportedTargets.isEmpty() ||
                    mode.supportedTargets.any { it.equals(cleaned, ignoreCase = true) }
            }
        }
    }

    fun allModes(): List<OrchestratorExecutorMode> = lock.withLock {
        modes.values.toList()
    }

    fun resetToDefaults() {
        lock.withLock {
            modes.clear()
            modes[defaultProgrammerMode.id] = defaultProgrammerMode
            modes[defaultHaCanvasMode.id] = defaultHaCanvasMode
        }
    }
}
