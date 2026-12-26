@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("AiStreamEvent")
sealed class JsAiStreamEvent(val type: String) {
    class Delta(
        val content: String? = null,
        val reasoningContent: String? = null,
        val toolCalls: Array<JsAiToolCallDelta> = emptyArray()
    ) : JsAiStreamEvent("delta")

    object Done : JsAiStreamEvent("done")

    class Error(val message: String) : JsAiStreamEvent("error")
}
