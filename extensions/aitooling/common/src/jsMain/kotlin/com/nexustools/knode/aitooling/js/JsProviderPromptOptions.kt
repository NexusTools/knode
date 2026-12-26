@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("ProviderPromptOptions")
class JsProviderPromptOptions(
    val reasoningMode: JsAiReasoningMode? = null,
    val onReasoningToken: ((String) -> Unit)? = null
)
