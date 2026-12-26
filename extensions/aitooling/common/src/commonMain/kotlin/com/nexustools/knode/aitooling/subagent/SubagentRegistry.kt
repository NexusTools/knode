package com.nexustools.knode.aitooling.subagent

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Thread-safe registry of [SubagentDefinition]s pre-populated with built-in `"self"` and
 * read-only `"research"` definitions.
 */
object SubagentRegistry {
    const val TYPE_SELF: String = "self"
    const val TYPE_RESEARCH: String = "research"

    private val lock = KNodePlatformLock()
    private val definitions = LinkedHashMap<String, SubagentDefinition>()

    val builtinSelfDefinition: SubagentDefinition = SubagentDefinition(
        typeName = TYPE_SELF,
        description = "General-purpose subagent inheriting the coordinator's executor, workspace, and tools.",
        systemPrompt = "You are a delegated subagent inheriting the coordinator's configuration and capabilities.",
        readOnly = false,
        allowedTools = emptySet(),
        allowNestedSubagents = true
    )

    val builtinResearchDefinition: SubagentDefinition = SubagentDefinition(
        typeName = TYPE_RESEARCH,
        description = "Read-only research subagent for exploring the workspace without making edits.",
        systemPrompt = "You are a read-only research subagent. Inspect files, search code, and report findings accurately without modifying workspace files.",
        readOnly = true,
        allowedTools = emptySet(),
        allowNestedSubagents = false
    )

    init {
        resetToDefaults()
    }

    fun register(definition: SubagentDefinition) {
        val key = definition.typeName.trim().lowercase()
        if (key.isEmpty()) {
            throw KNodeException(
                message = "SubagentDefinition typeName must not be blank.",
                code = "ERR_INVALID_SUBAGENT_DEF"
            )
        }
        lock.withLock {
            definitions[key] = definition.copy(typeName = key)
        }
    }

    fun unregister(typeName: String): SubagentDefinition? {
        val key = typeName.trim().lowercase()
        if (key.isEmpty()) return null
        return lock.withLock {
            definitions.remove(key)
        }
    }

    fun get(typeName: String): SubagentDefinition? {
        val key = typeName.trim().lowercase()
        if (key.isEmpty()) return null
        return lock.withLock {
            definitions[key]
        }
    }

    fun all(): List<SubagentDefinition> = lock.withLock {
        definitions.values.toList()
    }

    fun resetToDefaults() {
        lock.withLock {
            definitions.clear()
            definitions[TYPE_SELF] = builtinSelfDefinition
            definitions[TYPE_RESEARCH] = builtinResearchDefinition
        }
    }
}
