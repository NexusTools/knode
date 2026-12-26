@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import com.nexustools.knode.aitooling.js.internal.JsAiBridge
import com.nexustools.knode.aitooling.js.internal.toCore
import com.nexustools.knode.aitooling.js.internal.toJs
import com.nexustools.knode.aitooling.tools.AbstractAiTool
import com.nexustools.knode.aitooling.tools.AiToolCategory
import com.nexustools.knode.aitooling.tools.OpenAiToolFunctionParameters
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.codecs.js.JsBinaryValueCodec
import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.Promise

internal fun toJsToolResult(result: Any?): dynamic = when (result) {
    null -> null
    is BinaryValue -> JsBinaryValueCodec.fromBinaryValue(result)
    is Map<*, *>, is List<*> -> JsBinaryValueCodec.fromBinaryValue(BinaryObjectCodec.toValue(result))
    else -> result.asDynamic()
}

@JsExport
@JsName("AbstractAiTool")
abstract class JsAbstractAiTool {
    @JsExport.Ignore
    internal val coreDelegate: AbstractAiTool<Any?> = object : AbstractAiTool<Any?>() {
        override val name: String
            get() = this@JsAbstractAiTool.name

        override val category: AiToolCategory
            get() = this@JsAbstractAiTool.category.toCore()

        override val icon: String
            get() = this@JsAbstractAiTool.icon

        override val description: String
            get() = this@JsAbstractAiTool.description

        override val parameters: OpenAiToolFunctionParameters
            get() = this@JsAbstractAiTool.parameters.toCore()

        override fun isAvailableInContext(context: Any?): Boolean =
            this@JsAbstractAiTool.isAvailableInContext(unwrapPlanGateState(context))

        override fun onStreamArgsPreview(partialArgs: BinaryValue, rawArgsStr: String): String? =
            this@JsAbstractAiTool.onStreamArgsPreview(
                JsBinaryValueCodec.fromBinaryValue(partialArgs),
                rawArgsStr
            )

        override fun getLiveStatusLabel(partialArgs: BinaryValue, rawArgsStr: String): String =
            this@JsAbstractAiTool.getLiveStatusLabel(
                JsBinaryValueCodec.fromBinaryValue(partialArgs),
                rawArgsStr
            )

        override fun getCompletedStatusLabel(args: BinaryValue, result: Any?): String =
            this@JsAbstractAiTool.getCompletedStatusLabel(
                JsBinaryValueCodec.fromBinaryValue(args),
                toJsToolResult(result)
            )

        override suspend fun execute(context: Any?, args: BinaryValue): Any? {
            val rawResult = JsAiBridge.awaitDynamic(
                this@JsAbstractAiTool.execute(
                    unwrapPlanGateState(context),
                    JsBinaryValueCodec.fromBinaryValue(args)
                )
            )
            return when {
                rawResult == null || jsTypeOf(rawResult) == "undefined" -> null
                jsTypeOf(rawResult) == "string" -> rawResult as String
                else -> JsBinaryValueCodec.toBinaryValue(rawResult)
            }
        }
    }

    abstract val name: String
    abstract val category: JsAiToolCategory
    abstract val icon: String
    abstract val description: String
    abstract val parameters: JsOpenAiToolFunctionParameters

    open fun isAvailableInContext(context: dynamic = null): Boolean = true

    open fun onStreamArgsPreview(partialArgs: dynamic, rawArgsStr: String): String? = null

    open fun toOpenAiSchema(): JsOpenAiToolSchema = JsOpenAiToolSchema(
        type = "function",
        function = JsOpenAiToolFunction(
            name = name,
            description = description,
            parameters = parameters
        )
    )

    fun toTool(
        contextGetter: (() -> dynamic)? = null,
        nameOverride: String? = null,
        contextRule: JsToolContextRule? = null
    ): JsTool {
        val coreTool = coreDelegate.toTool(
            contextGetter = contextGetter?.let { getter -> { wrapPlanGateState(getter()) } },
            nameOverride = nameOverride,
            contextRule = contextRule?.toCore()
        )
        return wrapCoreTool(coreTool, contextRule)
    }

    abstract fun getLiveStatusLabel(partialArgs: dynamic, rawArgsStr: String): String

    abstract fun getCompletedStatusLabel(args: dynamic, result: dynamic): String

    abstract fun execute(context: dynamic, args: dynamic): Promise<dynamic>
}
