@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import com.nexustools.knode.schema.js.JsSchemaDescriptor
import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport

@JsExport
fun getDefaultOSConfigDir(appName: String = "AICore"): String =
    JsAiConfigFunctions.getDefaultOSConfigDir(appName)

@JsExport
fun getAiToolingSettingsSchema(): JsSchemaDescriptor =
    JsAiConfigFunctions.getAiToolingSettingsSchema()

@JsExport
fun parsePartialJson(jsonStr: String): dynamic =
    JsParserFunctions.parsePartialJson(jsonStr)

@JsExport
fun extractLiveThinkingAndReply(
    rawAccumulatedContent: String,
    explicitReasoningAccumulated: String = ""
): JsLiveThinkingAndReply =
    JsParserFunctions.extractLiveThinkingAndReply(rawAccumulatedContent, explicitReasoningAccumulated)

@JsExport
fun resolveReasoningConfig(rawModeOrMode: dynamic = null): JsResolvedReasoningConfig =
    JsReasoningFunctions.resolveReasoningConfig(rawModeOrMode)
