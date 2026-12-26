@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("AiStreamRequestPayload")
class JsAiStreamRequestPayload(
    val provider: String? = null,
    val model: String,
    val messages: Array<JsAiChatMessage>,
    val tools: Array<JsOpenAiToolSchema> = emptyArray(),
    val toolChoice: String = "auto",
    val stream: Boolean = true,
    val temperature: Double = 0.3,
    val reasoningEffort: String = "none",
    val reasoningLevel: JsAiReasoningLevel? = null,
    val maxReasoningTokens: Int? = null
)
