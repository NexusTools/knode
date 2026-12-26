@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("AiToolCallDelta")
class JsAiToolCallDelta(
    val index: Int = 0,
    val id: String? = null,
    val function: JsAiToolCallDeltaFunction? = null
)
