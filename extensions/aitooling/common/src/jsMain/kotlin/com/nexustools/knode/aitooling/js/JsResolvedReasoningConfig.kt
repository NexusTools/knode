@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("ResolvedReasoningConfig")
class JsResolvedReasoningConfig(
    val mode: JsAiReasoningMode,
    val openaiEffort: String? = null,
    val claudeThinkingType: String? = null,
    val claudeBudgetTokens: Int? = null,
    val geminiThinkingLevel: String? = null,
    val geminiThinkingBudget: Int? = null,
    val maxReasoningTokens: Int? = null
)
