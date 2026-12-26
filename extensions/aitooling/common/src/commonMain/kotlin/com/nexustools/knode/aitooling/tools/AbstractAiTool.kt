package com.nexustools.knode.aitooling.tools

import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.exception.KNodeException

/**
 * Abstract parent class for structured AI tools with live streaming status labels,
 * OpenAI function schema generation, and context-aware availability.
 */
abstract class AbstractAiTool<TContext> {
    abstract val name: String
    abstract val category: AiToolCategory
    abstract val icon: String
    abstract val description: String
    abstract val parameters: OpenAiToolFunctionParameters

    /**
     * Optional override restricting availability in specific [context] states.
     */
    open fun isAvailableInContext(context: TContext? = null): Boolean = true

    /**
     * Optional live preview string rendered while arguments stream in.
     */
    open fun onStreamArgsPreview(partialArgs: BinaryValue, rawArgsStr: String): String? = null

    open fun toOpenAiSchema(): OpenAiToolSchema = OpenAiToolSchema(
        type = "function",
        function = OpenAiToolFunction(
            name = name,
            description = description,
            parameters = parameters
        )
    )

    /**
     * Adapts this [AbstractAiTool] into a [Tool] instance bound to [contextGetter].
     */
    fun toTool(
        contextGetter: (() -> TContext)? = null,
        nameOverride: String? = null,
        contextRule: ToolContextRule<TContext>? = null
    ): Tool<TContext> {
        val toolName = nameOverride?.takeIf { it.isNotBlank() } ?: name
        val effectiveRule = contextRule ?: ToolContextRule(
            category = category,
            icon = icon,
            whenPredicate = { ctx -> isAvailableInContext(ctx) }
        )
        return Tool(
            name = toolName,
            description = description,
            jsonSchema = parameters.toBinaryValue(),
            executor = { args, explicitCtx ->
                val ctx = explicitCtx ?: contextGetter?.invoke()
                    ?: throw KNodeException(
                        message = "No execution context provided for tool '$toolName'.",
                        code = "ERR_MISSING_TOOL_CONTEXT"
                    )
                val res = execute(ctx, args)
                when (res) {
                    is AiToolResult -> res.text
                    null -> "null"
                    is String -> res
                    is BinaryValue -> BinaryObjectCodec.valueToJson(res)
                    else -> BinaryObjectCodec.encodeToJson(res)
                }
            },
            contextRule = effectiveRule
        )
    }

    /**
     * Returns a live human-readable status label while arguments stream in token-by-token.
     */
    abstract fun getLiveStatusLabel(partialArgs: BinaryValue, rawArgsStr: String): String

    /**
     * Returns a completed human-readable status label after execution finishes.
     */
    abstract fun getCompletedStatusLabel(args: BinaryValue, result: Any?): String

    /**
     * Executes the tool against [context] with parsed [args].
     */
    abstract suspend fun execute(context: TContext, args: BinaryValue): Any?

    companion object {
        fun toToolResult(raw: Any?): AiToolResult = when (raw) {
            is AiToolResult -> raw
            null -> AiToolResult(text = "null")
            is BinaryValue -> AiToolResult(text = BinaryObjectCodec.valueToJson(raw))
            is String -> AiToolResult(text = BinaryObjectCodec.encodeToJson(raw))
            else -> AiToolResult(text = BinaryObjectCodec.encodeToJson(raw))
        }
    }
}
