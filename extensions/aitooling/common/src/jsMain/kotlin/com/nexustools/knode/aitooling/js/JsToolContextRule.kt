@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import com.nexustools.knode.aitooling.tools.AiPlanGateContext
import com.nexustools.knode.aitooling.tools.ToolContextRule
import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

internal class JsPlanGateStateBox(val rawState: dynamic) : AiPlanGateContext {
    override val enforcePlanGate: Boolean
        get() = rawState != null && jsTypeOf(rawState) != "undefined" && (rawState.enforcePlanGate as? Boolean ?: false)

    override val hasTaskListBeenCreated: Boolean
        get() = rawState != null && jsTypeOf(rawState) != "undefined" && (rawState.hasTaskListBeenCreated as? Boolean ?: false)

    override val hasImplementationPlan: Boolean
        get() = rawState != null && jsTypeOf(rawState) != "undefined" && (rawState.hasImplementationPlan as? Boolean ?: false)
}

internal fun wrapPlanGateState(context: dynamic): Any? {
    if (context == null || jsTypeOf(context) == "undefined") return null
    if (context is JsPlanGateStateBox) return context as JsPlanGateStateBox
    return JsPlanGateStateBox(context)
}

internal fun unwrapPlanGateState(context: Any?): dynamic = when (context) {
    is JsPlanGateStateBox -> context.rawState
    else -> context.asDynamic()
}

@JsExport
@JsName("ToolContextRule")
class JsToolContextRule(
    val whenPredicate: ((dynamic) -> Boolean)? = null,
    val requiresPlanOrTaskList: Boolean = false,
    val hideAfterPlanOrTaskList: Boolean = false,
    val category: JsAiToolCategory? = null,
    val icon: String? = null
) {
    fun mergedWith(overrideRule: JsToolContextRule?): JsToolContextRule {
        if (overrideRule == null) return this
        return JsToolContextRule(
            whenPredicate = overrideRule.whenPredicate ?: whenPredicate,
            requiresPlanOrTaskList = overrideRule.requiresPlanOrTaskList || requiresPlanOrTaskList,
            hideAfterPlanOrTaskList = overrideRule.hideAfterPlanOrTaskList || hideAfterPlanOrTaskList,
            category = overrideRule.category ?: category,
            icon = overrideRule.icon ?: icon
        )
    }

    @JsExport.Ignore
    internal fun toCore(): ToolContextRule<Any?> = ToolContextRule(
        whenPredicate = whenPredicate?.let { pred ->
            { ctx: Any? -> pred(unwrapPlanGateState(ctx)) }
        },
        requiresPlanOrTaskList = requiresPlanOrTaskList,
        hideAfterPlanOrTaskList = hideAfterPlanOrTaskList,
        category = category?.toCore(),
        icon = icon
    )
}
