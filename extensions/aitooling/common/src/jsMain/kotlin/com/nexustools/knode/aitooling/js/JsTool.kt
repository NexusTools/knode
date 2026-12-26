@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import com.nexustools.knode.aitooling.js.internal.JsAiBridge
import com.nexustools.knode.aitooling.js.internal.JsAiBridge.jsPromise
import com.nexustools.knode.aitooling.js.internal.toJs
import com.nexustools.knode.aitooling.tools.Tool
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.codecs.js.JsBinaryValueCodec
import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.Promise

private fun coerceToolSchema(jsonSchema: dynamic): BinaryValue {
    if (jsonSchema == null || jsTypeOf(jsonSchema) == "undefined") {
        return BinaryValue.ofObject(mapOf("properties" to BinaryValue.ofObject(emptyMap())))
    }
    return JsBinaryValueCodec.toBinaryValue(jsonSchema)
}

internal fun wrapCoreTool(
    coreTool: Tool<Any?>,
    contextRule: JsToolContextRule? = null
): JsTool = JsTool(
    name = coreTool.name,
    description = coreTool.description,
    jsonSchema = null,
    executor = { _, _ -> "null" },
    contextRule = contextRule
).apply {
    attachCoreTool(coreTool)
}

@JsExport
@JsName("Tool")
class JsTool(
    val name: String,
    val description: String,
    jsonSchema: dynamic = null,
    executor: (args: dynamic, context: dynamic) -> dynamic,
    val contextRule: JsToolContextRule? = null
) {
    private var attachedCore: Tool<Any?>? = null

    private val lazyCore: Tool<Any?> by lazy {
        Tool(
            name = name,
            description = description,
            jsonSchema = coerceToolSchema(jsonSchema),
            executor = { args, ctx ->
                val rawResult = JsAiBridge.awaitDynamic(
                    executor(JsBinaryValueCodec.fromBinaryValue(args), unwrapPlanGateState(ctx))
                )
                when {
                    rawResult == null || jsTypeOf(rawResult) == "undefined" -> "null"
                    jsTypeOf(rawResult) == "string" -> rawResult as String
                    else -> BinaryObjectCodec.valueToJson(JsBinaryValueCodec.toBinaryValue(rawResult))
                }
            },
            contextRule = contextRule?.toCore()
        )
    }

    @JsExport.Ignore
    internal val delegate: Tool<Any?>
        get() = attachedCore ?: lazyCore

    @JsExport.Ignore
    internal fun attachCoreTool(coreTool: Tool<Any?>) {
        attachedCore = coreTool
    }

    val jsonSchema: dynamic
        get() = JsBinaryValueCodec.fromBinaryValue(delegate.jsonSchema)

    fun isAvailableInContext(context: dynamic = null): Boolean =
        delegate.isAvailableInContext(wrapPlanGateState(context))

    fun callTool(jsonString: String, context: dynamic = null): Promise<String> = jsPromise {
        delegate.callTool(jsonString, wrapPlanGateState(context))
    }

    fun toPromptString(): String = delegate.toPromptString()

    fun toOpenAiSchema(): JsOpenAiToolSchema = delegate.toOpenAiSchema().toJs()
}
