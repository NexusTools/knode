@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("ToolCallEnd")
class JsToolCallEnd(
    val id: String,
    val name: String,
    val args: String
)
