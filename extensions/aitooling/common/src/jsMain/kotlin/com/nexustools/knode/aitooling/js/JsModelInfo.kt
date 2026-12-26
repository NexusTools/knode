@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("ModelInfo")
class JsModelInfo(
    val id: String,
    val name: String,
    val contextWindow: Int,
    val maxOutputTokens: Int? = null,
    val inputCostPer1M: Double = 0.0,
    val outputCostPer1M: Double = 0.0,
    val cachedInputCostPer1M: Double? = null,
    val thinking: JsModelThinkingConfig? = null,
    val description: String? = null,
    val parameters: String? = null
)
