@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("AiToolCallDeltaFunction")
class JsAiToolCallDeltaFunction(
    val name: String? = null,
    val arguments: String? = null
)
