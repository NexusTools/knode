@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("QuickPromptChip")
class JsQuickPromptChip(
    val label: String,
    val prompt: String,
    val title: String
)
