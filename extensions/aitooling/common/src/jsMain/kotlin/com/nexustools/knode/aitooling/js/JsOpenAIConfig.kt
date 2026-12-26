@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("OpenAIConfig")
class JsOpenAIConfig(
    val apiKey: String = "",
    val model: String = "gpt-4o",
    val thinkingBudgetTokens: Int? = 2048
)
