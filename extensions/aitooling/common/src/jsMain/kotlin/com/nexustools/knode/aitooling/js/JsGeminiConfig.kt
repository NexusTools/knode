@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("GeminiConfig")
class JsGeminiConfig(
    val apiKey: String = "",
    val model: String = "gemini-2.5-flash"
)
