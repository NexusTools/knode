@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("AiChatMessage")
class JsAiChatMessage(
    val role: String,
    val content: String? = null,
    val name: String? = null,
    val toolCallId: String? = null,
    val toolCalls: Array<JsAiToolCallEntry>? = null
)
