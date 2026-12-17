package com.nexustools.knode.aitooling.tools

import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.exception.KNodeException
import kotlinx.coroutines.CancellationException

/**
 * Executable AI tool supporting JSON argument parsing, required-parameter validation,
 * OpenAI schema export, and context-dependent availability predicates.
 */
class Tool<TContext>(
    val name: String,
    val description: String,
    val jsonSchema: BinaryValue = BinaryValue.ofObject(
        mapOf("properties" to BinaryValue.ofObject(emptyMap()))
    ),
    private val executor: suspend (BinaryValue, TContext?) -> String,
    val contextRule: ToolContextRule<TContext>? = null
) {
    /**
     * Evaluates whether this tool is available in [context] using [contextRule] and [AiPlanGateContext].
     */
    fun isAvailableInContext(context: TContext? = null): Boolean {
        if (context == null) return true
        return evaluateAvailability(name, contextRule, context)
    }

    /**
     * Parses [jsonString], validates required parameters, and executes this tool.
     */
    suspend fun callTool(jsonString: String, context: TContext? = null): String {
        val parsedArgs = if (jsonString.isBlank()) {
            BinaryValue.ofObject(emptyMap())
        } else {
            val parsed = try {
                BinaryObjectCodec.jsonToValue(jsonString)
            } catch (err: Throwable) {
                if (err is CancellationException) throw err
                throw KNodeException(
                    message = "Invalid JSON arguments provided for tool $name: ${err.message}",
                    cause = err,
                    code = "ERR_INVALID_TOOL_ARGS"
                )
            }
            if (!parsed.isObject && !parsed.isMap) {
                throw KNodeException(
                    message = "Invalid JSON arguments provided for tool $name: expected JSON object",
                    code = "ERR_INVALID_TOOL_ARGS"
                )
            }
            parsed
        }

        validateArgs(parsedArgs)
        return executor(parsedArgs, context)
    }

    private fun validateArgs(args: BinaryValue) {
        val requiredArr = jsonSchema["required"]
        if (requiredArr != null && requiredArr.isArray) {
            for (item in requiredArr.arrayElements) {
                val reqProp = item.asString() ?: continue
                if (!args.mapEntries.containsKey(reqProp)) {
                    throw KNodeException(
                        message = "Missing required parameter '$reqProp' for tool '$name'",
                        code = "ERR_MISSING_TOOL_ARG"
                    )
                }
            }
        }
    }

    /**
     * Returns the formatted prompt representation for injection into text-based system prompts.
     */
    fun toPromptString(): String {
        val props = jsonSchema["properties"] ?: BinaryValue.ofObject(emptyMap())
        return "// $description\n$name(${BinaryObjectCodec.valueToJson(props)})"
    }

    /**
     * Returns the OpenAI/Anthropic/Gemini-compatible function tool schema, stripping any leading `@`.
     */
    fun toOpenAiSchema(): OpenAiToolSchema {
        val props = jsonSchema["properties"]?.mapEntries ?: emptyMap()
        val reqList = jsonSchema["required"]
            ?.arrayElements
            ?.mapNotNull { it.asString() }
            ?.takeIf { it.isNotEmpty() }
        return OpenAiToolSchema(
            type = "function",
            function = OpenAiToolFunction(
                name = name.removePrefix("@"),
                description = description,
                parameters = OpenAiToolFunctionParameters(
                    type = "object",
                    properties = props,
                    required = reqList
                )
            )
        )
    }

    internal companion object {
        fun <TContext> evaluateAvailability(
            toolName: String,
            rule: ToolContextRule<TContext>?,
            context: TContext
        ): Boolean {
            if (rule?.whenPredicate != null && !rule.whenPredicate.invoke(context)) {
                return false
            }
            val gateCtx = context as? AiPlanGateContext
            val planReady = gateCtx != null && (gateCtx.hasTaskListBeenCreated || gateCtx.hasImplementationPlan)
            if (rule?.hideAfterPlanOrTaskList == true && planReady) {
                return false
            }
            if (rule?.requiresPlanOrTaskList == true && !planReady) {
                return false
            }
            if (gateCtx != null && gateCtx.enforcePlanGate) {
                return if (planReady) {
                    toolName != "@create_task_list"
                } else {
                    toolName.startsWith("@")
                }
            }
            return true
        }
    }
}
