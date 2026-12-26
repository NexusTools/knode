@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.aitooling.js

import com.nexustools.knode.aitooling.js.internal.toCore
import com.nexustools.knode.aitooling.js.internal.toJs
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic

@JsExport
@JsName("ReasoningFunctions")
class JsReasoningFunctions private constructor() {
    companion object {
        @JsStatic
        fun resolveReasoningConfig(rawModeOrMode: dynamic = null): JsResolvedReasoningConfig = when {
            rawModeOrMode is JsAiReasoningMode ->
                com.nexustools.knode.aitooling.providers.resolveReasoningConfig((rawModeOrMode as JsAiReasoningMode).toCore()).toJs()
            rawModeOrMode == null || jsTypeOf(rawModeOrMode) == "undefined" ->
                com.nexustools.knode.aitooling.providers.resolveReasoningConfig(null as String?).toJs()
            else ->
                com.nexustools.knode.aitooling.providers.resolveReasoningConfig(rawModeOrMode.toString()).toJs()
        }
    }
}
