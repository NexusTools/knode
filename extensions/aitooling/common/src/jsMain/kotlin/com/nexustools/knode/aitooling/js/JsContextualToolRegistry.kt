@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import com.nexustools.knode.aitooling.js.internal.JsAiBridge.jsPromise
import com.nexustools.knode.aitooling.js.internal.toJs
import com.nexustools.knode.aitooling.tools.ContextualToolRegistry
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.codecs.js.JsBinaryValueCodec
import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.Promise

@JsExport
@JsName("ContextualToolRegistry")
class JsContextualToolRegistry(
    initialAiTools: Array<JsAbstractAiTool> = emptyArray()
) {
    internal val delegate: ContextualToolRegistry<Any?> = ContextualToolRegistry()
    private val jsToolsByName = LinkedHashMap<String, JsTool>()
    private val jsAiToolsByName = LinkedHashMap<String, JsAbstractAiTool>()

    init {
        for (aiTool in initialAiTools) {
            registerAiTool(aiTool)
        }
    }

    fun registerTool(tool: JsTool, rule: JsToolContextRule? = null) {
        val effectiveRule = when {
            tool.contextRule != null -> tool.contextRule.mergedWith(rule)
            rule != null -> rule
            else -> null
        }
        val registeredTool = if (effectiveRule !== tool.contextRule) {
            wrapCoreTool(tool.delegate, effectiveRule)
        } else {
            tool
        }
        jsToolsByName[tool.name] = registeredTool
        delegate.registerTool(tool.delegate, rule?.toCore())
    }

    fun registerAiTool(
        aiTool: JsAbstractAiTool,
        rule: JsToolContextRule? = null,
        contextGetter: (() -> dynamic)? = null
    ) {
        jsAiToolsByName[aiTool.name] = aiTool
        delegate.registerAiTool(
            aiTool = aiTool.coreDelegate,
            rule = rule?.toCore(),
            contextGetter = contextGetter?.let { getter -> { wrapPlanGateState(getter()) } }
        )
        delegate.getTool(aiTool.name)?.let { coreTool ->
            jsToolsByName[aiTool.name] = wrapCoreTool(coreTool, rule)
        }
    }

    fun unregisterTool(name: String) {
        jsToolsByName.remove(name)
        jsAiToolsByName.remove(name)
        delegate.unregisterTool(name)
    }

    fun getTool(name: String): JsTool? =
        jsToolsByName[name] ?: delegate.getTool(name)?.let { wrapCoreTool(it, null) }

    fun getAiTool(name: String): JsAbstractAiTool? = jsAiToolsByName[name]

    fun getAllTools(): Array<JsTool> =
        delegate.getAllTools().map { coreTool ->
            jsToolsByName[coreTool.name] ?: wrapCoreTool(coreTool, null)
        }.toTypedArray()

    fun getAllAiTools(): Array<JsAbstractAiTool> =
        jsAiToolsByName.values.toTypedArray()

    fun getActiveTools(context: dynamic = null): Array<JsTool> =
        delegate.getActiveTools(wrapPlanGateState(context)).map { coreTool ->
            jsToolsByName[coreTool.name] ?: wrapCoreTool(coreTool, null)
        }.toTypedArray()

    fun getActiveAiTools(context: dynamic = null): Array<JsAbstractAiTool> =
        delegate.getActiveAiTools(wrapPlanGateState(context)).mapNotNull { coreAiTool ->
            jsAiToolsByName[coreAiTool.name]
        }.toTypedArray()

    fun getActiveToolNames(context: dynamic = null): Array<String> =
        delegate.getActiveToolNames(wrapPlanGateState(context)).toTypedArray()

    fun getOpenAiToolsSchema(context: dynamic = null): Array<JsOpenAiToolSchema> =
        delegate.getOpenAiToolsSchema(wrapPlanGateState(context)).map { it.toJs() }.toTypedArray()

    fun buildToolsPromptSection(context: dynamic = null): String =
        delegate.buildToolsPromptSection(wrapPlanGateState(context))

    fun executeTool(
        name: String,
        context: dynamic,
        args: dynamic = null
    ): Promise<dynamic> = jsPromise {
        val bvArgs = if (args == null || jsTypeOf(args) == "undefined") {
            BinaryValue.ofObject(emptyMap())
        } else {
            JsBinaryValueCodec.toBinaryValue(args)
        }
        val result = delegate.executeTool(name, wrapPlanGateState(context), bvArgs)
        toJsToolResult(result)
    }

    fun getLiveToolStatusLabel(
        toolName: String,
        partialArgs: dynamic,
        rawArgsStr: String
    ): String = delegate.getLiveToolStatusLabel(
        toolName = toolName,
        partialArgs = JsBinaryValueCodec.toBinaryValue(partialArgs),
        rawArgsStr = rawArgsStr
    )

    fun getCompletedToolStatusLabel(
        toolName: String,
        args: dynamic,
        result: dynamic
    ): String = delegate.getCompletedToolStatusLabel(
        toolName = toolName,
        args = JsBinaryValueCodec.toBinaryValue(args),
        result = result
    )
}
