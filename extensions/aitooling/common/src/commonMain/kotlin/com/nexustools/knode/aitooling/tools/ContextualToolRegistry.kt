package com.nexustools.knode.aitooling.tools

import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.exception.KNodeException

/**
 * Context-aware tool registry managing both [Tool] and [AbstractAiTool] registrations.
 */
class ContextualToolRegistry<TContext>(
    initialAiTools: List<AbstractAiTool<TContext>> = emptyList()
) {
    private val toolsMap = LinkedHashMap<String, Tool<TContext>>()
    private val aiToolsMap = LinkedHashMap<String, AbstractAiTool<TContext>>()
    private val rulesMap = LinkedHashMap<String, ToolContextRule<TContext>>()

    init {
        for (tool in initialAiTools) {
            registerAiTool(tool)
        }
    }

    fun registerTool(tool: Tool<TContext>, rule: ToolContextRule<TContext>? = null) {
        toolsMap[tool.name] = tool
        val merged = when {
            tool.contextRule != null -> tool.contextRule.mergedWith(rule)
            rule != null -> rule
            else -> null
        }
        if (merged != null) {
            rulesMap[tool.name] = merged
        }
    }

    fun registerAiTool(
        aiTool: AbstractAiTool<TContext>,
        rule: ToolContextRule<TContext>? = null,
        contextGetter: (() -> TContext)? = null
    ) {
        aiToolsMap[aiTool.name] = aiTool
        if (rule != null) {
            rulesMap[aiTool.name] = rule
        }
        toolsMap[aiTool.name] = aiTool.toTool(
            contextGetter = contextGetter,
            contextRule = rule
        )
    }

    fun unregisterTool(name: String) {
        toolsMap.remove(name)
        aiToolsMap.remove(name)
        rulesMap.remove(name)
    }

    fun getTool(name: String): Tool<TContext>? = toolsMap[name]

    fun getToolRule(name: String): ToolContextRule<TContext>? = rulesMap[name]

    fun getAiTool(name: String): AbstractAiTool<TContext>? = aiToolsMap[name]

    fun getAllTools(): List<Tool<TContext>> = toolsMap.values.toList()

    fun getAllAiTools(): List<AbstractAiTool<TContext>> = aiToolsMap.values.toList()

    fun getActiveTools(context: TContext? = null): List<Tool<TContext>> {
        if (context == null) return getAllTools()
        return toolsMap.values.filter { tool -> isToolActive(tool.name, context) }
    }

    fun getActiveAiTools(context: TContext? = null): List<AbstractAiTool<TContext>> {
        if (context == null) return getAllAiTools()
        return aiToolsMap.values.filter { aiTool -> isAiToolActive(aiTool, context) }
    }

    fun getActiveToolNames(context: TContext? = null): List<String> =
        getActiveTools(context).map { it.name }

    fun getOpenAiToolsSchema(context: TContext? = null): List<OpenAiToolSchema> =
        if (aiToolsMap.isNotEmpty()) {
            getActiveAiTools(context).map { it.toOpenAiSchema() }
        } else {
            getActiveTools(context).map { it.toOpenAiSchema() }
        }

    fun buildToolsPromptSection(context: TContext? = null): String = buildString {
        append("\n\n## Available Tools\n")
        for (tool in getActiveTools(context)) {
            append(tool.toPromptString())
            append('\n')
        }
    }

    suspend fun executeTool(
        name: String,
        context: TContext,
        args: BinaryValue = BinaryValue.ofObject(emptyMap())
    ): Any? {
        val aiTool = aiToolsMap[name]
        if (aiTool != null) {
            if (!isAiToolActive(aiTool, context)) {
                throw KNodeException(
                    message = "Tool '$name' is not available in the current context.",
                    code = "ERR_TOOL_UNAVAILABLE"
                )
            }
            return aiTool.execute(context, args)
        }
        val stdTool = toolsMap[name]
            ?: throw KNodeException(
                message = "Tool '$name' is not registered.",
                code = "ERR_TOOL_NOT_FOUND"
            )
        if (!isToolActive(name, context)) {
            throw KNodeException(
                message = "Tool '$name' is not available in the current context.",
                code = "ERR_TOOL_UNAVAILABLE"
            )
        }
        return stdTool.callTool(BinaryObjectCodec.valueToJson(args), context)
    }

    fun getLiveToolStatusLabel(
        toolName: String,
        partialArgs: BinaryValue,
        rawArgsStr: String
    ): String {
        val aiTool = aiToolsMap[toolName]
        if (aiTool != null) {
            return "${aiTool.icon} ${aiTool.getLiveStatusLabel(partialArgs, rawArgsStr)}"
        }
        val icon = rulesMap[toolName]?.icon ?: "🔧"
        return "$icon Running $toolName..."
    }

    fun getCompletedToolStatusLabel(
        toolName: String,
        args: BinaryValue,
        result: Any?
    ): String {
        val aiTool = aiToolsMap[toolName]
        if (aiTool != null) {
            return aiTool.getCompletedStatusLabel(args, result)
        }
        return "Executed $toolName"
    }

    private fun isAiToolActive(aiTool: AbstractAiTool<TContext>, context: TContext): Boolean {
        val rule = rulesMap[aiTool.name]
        if (rule != null && !Tool.evaluateAvailability(aiTool.name, rule, context)) {
            return false
        }
        return aiTool.isAvailableInContext(context)
    }

    private fun isToolActive(toolName: String, context: TContext): Boolean {
        val rule = rulesMap[toolName]
        if (rule != null && !Tool.evaluateAvailability(toolName, rule, context)) {
            return false
        }
        val aiTool = aiToolsMap[toolName]
        if (aiTool != null && !aiTool.isAvailableInContext(context)) {
            return false
        }
        return toolsMap[toolName]?.isAvailableInContext(context) ?: false
    }
}
