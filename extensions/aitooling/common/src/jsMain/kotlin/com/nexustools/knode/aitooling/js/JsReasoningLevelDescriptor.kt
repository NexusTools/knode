@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("ReasoningLevelDescriptor")
class JsReasoningLevelDescriptor(
    val level: JsAiReasoningLevel,
    val title: String,
    val desc: String,
    val badge: String,
    val shortLabel: String? = null
)
