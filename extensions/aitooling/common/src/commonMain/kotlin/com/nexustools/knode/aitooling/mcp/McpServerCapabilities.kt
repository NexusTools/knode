package com.nexustools.knode.aitooling.mcp

import com.nexustools.knode.codecs.BinaryValue

/**
 * Capability flags advertised by an MCP server during `initialize`.
 */
data class McpServerCapabilities(
    val hasTools: Boolean = false,
    val toolsListChanged: Boolean? = null,
    val hasResources: Boolean = false,
    val resourcesSubscribe: Boolean? = null,
    val resourcesListChanged: Boolean? = null,
    val hasPrompts: Boolean = false,
    val promptsListChanged: Boolean? = null,
    val raw: BinaryValue? = null
) {
    fun toBinaryValue(): BinaryValue {
        val fields = linkedMapOf<String, BinaryValue>()
        if (hasTools) {
            val toolFields = linkedMapOf<String, BinaryValue>()
            toolsListChanged?.let { toolFields["listChanged"] = BinaryValue.ofBoolean(it) }
            fields["tools"] = BinaryValue.ofObject(toolFields)
        }
        if (hasResources) {
            val resFields = linkedMapOf<String, BinaryValue>()
            resourcesSubscribe?.let { resFields["subscribe"] = BinaryValue.ofBoolean(it) }
            resourcesListChanged?.let { resFields["listChanged"] = BinaryValue.ofBoolean(it) }
            fields["resources"] = BinaryValue.ofObject(resFields)
        }
        if (hasPrompts) {
            val promptFields = linkedMapOf<String, BinaryValue>()
            promptsListChanged?.let { promptFields["listChanged"] = BinaryValue.ofBoolean(it) }
            fields["prompts"] = BinaryValue.ofObject(promptFields)
        }
        return BinaryValue.ofObject(fields)
    }

    companion object {
        fun fromBinaryValue(value: BinaryValue?): McpServerCapabilities {
            if (value == null || value.isNull || (!value.isObject && !value.isMap)) {
                return McpServerCapabilities(raw = value)
            }
            val toolsVal = value["tools"]?.takeIf { !it.isNull }
            val resourcesVal = value["resources"]?.takeIf { !it.isNull }
            val promptsVal = value["prompts"]?.takeIf { !it.isNull }
            return McpServerCapabilities(
                hasTools = toolsVal != null,
                toolsListChanged = toolsVal?.get("listChanged")?.takeIf { !it.isNull }?.asBoolean(),
                hasResources = resourcesVal != null,
                resourcesSubscribe = resourcesVal?.get("subscribe")?.takeIf { !it.isNull }?.asBoolean(),
                resourcesListChanged = resourcesVal?.get("listChanged")?.takeIf { !it.isNull }?.asBoolean(),
                hasPrompts = promptsVal != null,
                promptsListChanged = promptsVal?.get("listChanged")?.takeIf { !it.isNull }?.asBoolean(),
                raw = value
            )
        }
    }
}
