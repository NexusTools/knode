@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic

@JsExport
@JsName("ProviderType")
enum class JsProviderType(val wireId: String) {
    OPENAI("openai"),
    CLAUDE("claude"),
    GEMINI("gemini"),
    GROK("grok"),
    CUSTOM_OPENAI("custom-openai"),
    CUSTOM_CLAUDE("custom-claude"),
    LM_STUDIO("lmstudio"),
    ANTIGRAVITY("antigravity"),
    ANTIGRAVITY_CLI("antigravity-cli"),
    ANTIGRAVITY_PYTHON("antigravity-python"),
    COPILOT("copilot"),
    NONE("");

    companion object {
        @JsStatic
        fun fromWireId(wireId: String?): JsProviderType? {
            val normalized = wireId?.trim().orEmpty()
            return entries.firstOrNull { it.wireId == normalized }
        }
    }
}
