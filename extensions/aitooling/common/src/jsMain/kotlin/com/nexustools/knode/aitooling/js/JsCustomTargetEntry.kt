@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("CustomTargetEntry")
class JsCustomTargetEntry(
    val id: String = "",
    val label: String = "",
    val baseUrl: String = "",
    val apiKey: String = "",
    val model: String = "",
    val contextWindow: Int? = null,
    val inputCostPer1M: Double? = null,
    val outputCostPer1M: Double? = null
)
