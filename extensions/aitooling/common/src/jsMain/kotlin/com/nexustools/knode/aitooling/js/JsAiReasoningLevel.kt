@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic

@JsExport
@JsName("AiReasoningLevel")
enum class JsAiReasoningLevel(val wireValue: String) {
    LOW("low"),
    MEDIUM("medium"),
    MAX("max");

    companion object {
        @JsStatic
        fun fromWireValue(value: String?): JsAiReasoningLevel? =
            entries.firstOrNull { it.wireValue.equals(value?.trim(), ignoreCase = true) }
    }
}
