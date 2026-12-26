@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("ClaudeConfig")
class JsClaudeConfig(
    val apiKey: String = "",
    val model: String = "claude-3-5-sonnet-20241022",
    val thinkingBudgetTokens: Int? = 2048
)
