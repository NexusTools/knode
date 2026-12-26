@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("AiToolCallEntry")
class JsAiToolCallEntry(
    val id: String,
    val type: String = "function",
    val function: JsAiToolCallFunction
)
