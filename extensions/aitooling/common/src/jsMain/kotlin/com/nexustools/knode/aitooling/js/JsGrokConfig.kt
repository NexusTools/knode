@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("GrokConfig")
class JsGrokConfig(
    val apiKey: String = "",
    val model: String = "grok-2"
)
