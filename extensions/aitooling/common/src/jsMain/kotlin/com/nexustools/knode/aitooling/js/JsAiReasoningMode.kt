@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic

@JsExport
@JsName("AiReasoningMode")
enum class JsAiReasoningMode(val wireValue: String) {
    NONE("none"),
    LOW("low"),
    MEDIUM("medium"),
    MAX("max");

    companion object {
        @JsStatic
        fun fromWireValue(value: String?): JsAiReasoningMode {
            val cleaned = value?.trim()?.lowercase().orEmpty()
            return when (cleaned) {
                "", "none" -> NONE
                "low" -> LOW
                "max", "high" -> MAX
                else -> MEDIUM
            }
        }

        @JsStatic
        fun fromLevel(level: JsAiReasoningLevel): JsAiReasoningMode = when (level) {
            JsAiReasoningLevel.LOW -> LOW
            JsAiReasoningLevel.MEDIUM -> MEDIUM
            JsAiReasoningLevel.MAX -> MAX
        }
    }
}
