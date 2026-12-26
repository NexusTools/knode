@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("AiPlanGateContext")
interface JsAiPlanGateContext {
    val enforcePlanGate: Boolean
        get() = false
    val hasTaskListBeenCreated: Boolean
        get() = false
    val hasImplementationPlan: Boolean
        get() = false
}
